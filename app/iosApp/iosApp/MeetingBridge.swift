import AVFoundation
import Foundation
import Shared
import Speech

/// «Запись встречи»: one microphone feeds two things at once.
/// * The sound goes into an AAC (.m4a) file for the whole meeting, without the paused parts.
/// * The speech recogniser gets the same sound in requests of about 50 seconds (Apple's limit is about a minute);
///   each finished request becomes a piece of text with the second it started at. Russian, Ukrainian and English
///   use the same `SFSpeechRecognizer` as dictation, which works for languages Siri itself does not speak.
/// The screen stays on while recording (Kotlin sets it), and recording goes on with the screen locked (audio background mode).
final class MeetingBridge: NSObject, IosMeetingBridge {
    private let engine = AVAudioEngine()
    private var recognizer: SFSpeechRecognizer?
    /// Read on the audio thread, replaced on the main thread: always through `lock`.
    private var _request: SFSpeechAudioBufferRecognitionRequest?
    private let lock = NSLock()
    private var request: SFSpeechAudioBufferRecognitionRequest? {
        get { lock.lock(); defer { lock.unlock() }; return _request }
        set { lock.lock(); _request = newValue; lock.unlock() }
    }
    private var task: SFSpeechRecognitionTask?
    private var file: AVAudioFile?
    private var url: URL?
    private var rotate: Timer?
    private var paused = false
    private var running = false
    /// Seconds of sound kept so far (pauses excluded) and where the current request began.
    private var frames: AVAudioFramePosition = 0
    private var sampleRate: Double = 44100
    private var pieceStart = 0
    private var lastLevel = Date.distantPast

    private var onPartial: ((String) -> Void)?
    private var onPiece: ((String, KotlinInt) -> Void)?
    private var onLevel: ((KotlinFloat) -> Void)?
    private var onError: ((KotlinInt) -> Void)?
    private var pendingTasks = 0
    private var finish: (() -> Void)?
    /// The file's format, fixed at the start; sound from another microphone (headphones) is converted to it.
    private var fileFormat: AVAudioFormat?
    private var converter: AVAudioConverter?
    /// Paused by the system (a phone call, Siri), not by the person: resumed by itself afterwards.
    private var interrupted = false
    private var observers: [NSObjectProtocol] = []
    private let fileJob = FileTranscriber()

    /// A sound file to text (MeetingRecorder.transcribe): codes 0 done, 1 not allowed, 4 no recogniser, 5 unreadable.
    func transcribeFile(data: Data, name: String, locale: String, onFilePiece: @escaping (String, KotlinInt) -> Void,
                        onFileProgress: @escaping (KotlinInt, KotlinInt) -> Void, onFileDone: @escaping (KotlinInt) -> Void) {
        SFSpeechRecognizer.requestAuthorization { status in
            DispatchQueue.main.async {
                guard status == .authorized else { onFileDone(KotlinInt(int: 1)); return }
                guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: locale)) else { onFileDone(KotlinInt(int: 4)); return }
                let ext = (name as NSString).pathExtension.isEmpty ? "m4a" : (name as NSString).pathExtension
                let url = FileManager.default.temporaryDirectory.appendingPathComponent("transcribe-\(UUID().uuidString).\(ext)")
                guard (try? data.write(to: url)) != nil else { onFileDone(KotlinInt(int: 5)); return }
                self.fileJob.run(url: url, recognizer: recognizer,
                    onPiece: { text, at in DispatchQueue.main.async { onFilePiece(text, KotlinInt(int: Int32(at))) } },
                    onProgress: { done, total in DispatchQueue.main.async { onFileProgress(KotlinInt(int: Int32(done)), KotlinInt(int: Int32(total))) } },
                    onDone: { code in
                        try? FileManager.default.removeItem(at: url)
                        DispatchQueue.main.async { onFileDone(KotlinInt(int: Int32(code))) }
                    })
            }
        }
    }

    func stopTranscribing() { fileJob.cancel() }

    // MARK: listening to a meeting

    private var player: AVAudioPlayer?

    func loadSound(data: Data) -> Double {
        player?.stop()
        guard let p = try? AVAudioPlayer(data: data) else { player = nil; return -1 }
        p.enableRate = true
        p.prepareToPlay()
        player = p
        return p.duration
    }

    func playSound(from: Double, rate: Float) {
        guard let p = player, !running else { return }
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .spokenAudio)
        try? session.setActive(true)
        p.currentTime = max(0, min(from, p.duration))
        p.rate = rate
        p.play()
    }

    func pauseSound() { player?.pause() }
    func soundPosition() -> Double { player?.currentTime ?? 0 }
    func soundPlaying() -> Bool { player?.isPlaying ?? false }

    func closeSound() {
        guard let p = player else { return }
        p.stop()
        player = nil
        if !running { try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) }
    }

    func isAvailable(locale: String) -> Bool { SFSpeechRecognizer(locale: Locale(identifier: locale))?.isAvailable ?? false }
    func isOnDevice(locale: String) -> Bool { SFSpeechRecognizer(locale: Locale(identifier: locale))?.supportsOnDeviceRecognition ?? false }

    private var seconds: Int { Int(Double(frames) / sampleRate) }

    func start(locale: String, onPartial: @escaping (String) -> Void, onPiece: @escaping (String, KotlinInt) -> Void,
               onLevel: @escaping (KotlinFloat) -> Void, onError: @escaping (KotlinInt) -> Void) {
        self.onPartial = onPartial; self.onPiece = onPiece; self.onLevel = onLevel; self.onError = onError
        recognizer = SFSpeechRecognizer(locale: Locale(identifier: locale))
        SFSpeechRecognizer.requestAuthorization { status in
            DispatchQueue.main.async {
                guard status == .authorized else { onError(KotlinInt(int: 1)); return }
                AVAudioSession.sharedInstance().requestRecordPermission { granted in
                    DispatchQueue.main.async {
                        guard granted else { onError(KotlinInt(int: 1)); return }
                        self.begin()
                    }
                }
            }
        }
    }

    private func begin() {
        guard let recognizer, recognizer.isAvailable else { onError?(KotlinInt(int: 4)); return }
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playAndRecord, mode: .spokenAudio, options: [.allowBluetooth, .defaultToSpeaker])
            try session.setActive(true, options: .notifyOthersOnDeactivation)
        } catch { onError?(KotlinInt(int: 4)); return }

        let input = engine.inputNode
        let format = input.outputFormat(forBus: 0)
        sampleRate = format.sampleRate
        let name = "meeting-\(Int(Date().timeIntervalSince1970)).m4a"
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(name)
        self.url = url
        file = try? AVAudioFile(forWriting: url, settings: [
            AVFormatIDKey: kAudioFormatMPEG4AAC,
            AVSampleRateKey: format.sampleRate,
            AVNumberOfChannelsKey: format.channelCount,
            AVEncoderBitRateKey: 48000,
        ], commonFormat: format.commonFormat, interleaved: format.isInterleaved)
        fileFormat = format
        frames = 0
        newRequest()
        installTap()
        engine.prepare()
        do { try engine.start() } catch { teardown(); onError?(KotlinInt(int: 4)); return }
        running = true
        rotate = Timer.scheduledTimer(withTimeInterval: 50, repeats: true) { [weak self] _ in self?.nextPiece() }
        observe()
    }

    private func installTap() {
        let input = engine.inputNode
        let format = input.outputFormat(forBus: 0)
        converter = nil
        if let ff = fileFormat, ff != format { converter = AVAudioConverter(from: format, to: ff) }
        input.installTap(onBus: 0, bufferSize: 4096, format: format) { [weak self] buffer, _ in
            guard let self, !self.paused else { return }
            self.request?.append(buffer)
            self.write(buffer)
            self.level(buffer)
        }
    }

    /// Into the file, converted when the microphone changed in the middle of the meeting.
    private func write(_ buffer: AVAudioPCMBuffer) {
        guard let file else { return }
        guard let converter, let ff = fileFormat else {
            try? file.write(from: buffer)
            frames += AVAudioFramePosition(buffer.frameLength)
            return
        }
        let capacity = AVAudioFrameCount(Double(buffer.frameLength) * ff.sampleRate / buffer.format.sampleRate) + 32
        guard let out = AVAudioPCMBuffer(pcmFormat: ff, frameCapacity: capacity) else { return }
        var fed = false
        var error: NSError?
        converter.convert(to: out, error: &error) { _, status in
            if fed { status.pointee = .noDataNow; return nil }
            fed = true
            status.pointee = .haveData
            return buffer
        }
        if error == nil, out.frameLength > 0 {
            try? file.write(from: out)
            frames += AVAudioFramePosition(out.frameLength)
        }
    }

    /// A phone call or Siri stops the microphone: the recording pauses and goes on by itself afterwards.
    /// Plugging in headphones restarts the engine with the new microphone.
    private func observe() {
        let nc = NotificationCenter.default
        observers.append(nc.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] note in
            guard let self, self.running,
                  let raw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                  let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
            if type == .began {
                if !self.paused { self.interrupted = true; self.pause() }
            } else if self.interrupted {
                self.interrupted = false
                self.restartEngine()
                self.resume()
            }
        })
        observers.append(nc.addObserver(forName: .AVAudioEngineConfigurationChange, object: engine, queue: .main) { [weak self] _ in
            guard let self, self.running else { return }
            self.restartEngine()
        })
    }

    private func restartEngine() {
        if engine.isRunning { engine.stop() }
        engine.inputNode.removeTap(onBus: 0)
        try? AVAudioSession.sharedInstance().setActive(true, options: .notifyOthersOnDeactivation)
        installTap()
        engine.prepare()
        if (try? engine.start()) == nil { onError?(KotlinInt(int: 4)) }
    }

    /// A new recognition request; the old one ends its audio and reports its text when done.
    private func newRequest() {
        guard let recognizer else { return }
        let r = SFSpeechAudioBufferRecognitionRequest()
        r.shouldReportPartialResults = true
        r.taskHint = .dictation
        if #available(iOS 16.0, *) { r.addsPunctuation = true }
        if recognizer.supportsOnDeviceRecognition { r.requiresOnDeviceRecognition = true }
        request = r
        let at = seconds
        pieceStart = at
        pendingTasks += 1
        var last = ""
        var done = false
        task = recognizer.recognitionTask(with: r) { [weak self] result, error in
            DispatchQueue.main.async {
                guard let self, !done else { return }
                if let result {
                    last = result.bestTranscription.formattedString
                    if result.isFinal { done = true; self.deliver(last, at: at) }
                    else if self.request === r { self.onPartial?(last) }
                } else if error != nil {
                    done = true
                    self.deliver(last, at: at)
                }
            }
        }
    }

    private func deliver(_ text: String, at: Int) {
        if !text.trimmingCharacters(in: .whitespaces).isEmpty { onPiece?(text, KotlinInt(int: Int32(at))) }
        pendingTasks -= 1
        if pendingTasks <= 0, let finish { self.finish = nil; finish() }
    }

    private func nextPiece() {
        guard running, !paused else { return }
        let old = request
        newRequest()
        old?.endAudio()
    }

    private func level(_ buffer: AVAudioPCMBuffer) {
        let now = Date()
        guard now.timeIntervalSince(lastLevel) > 0.12, let data = buffer.floatChannelData?[0] else { return }
        lastLevel = now
        let n = Int(buffer.frameLength)
        var sum: Float = 0
        for i in stride(from: 0, to: n, by: 4) { sum += data[i] * data[i] }
        let rms = sqrt(sum / Float(max(1, n / 4)))
        let v = min(1, max(0, (20 * log10(max(rms, 0.000_01)) + 55) / 50))
        DispatchQueue.main.async { self.onLevel?(KotlinFloat(float: v)) }
    }

    func pause() {
        guard running else { return }
        paused = true
        // The words said so far become a piece now, so nothing waits through the pause.
        let old = request
        request = nil
        old?.endAudio()
    }

    func resume() {
        guard running, paused else { return }
        newRequest()
        paused = false
    }

    func stop(onDone: @escaping (Data?, KotlinInt) -> Void) {
        guard running else { onDone(nil, KotlinInt(int: 0)); return }
        running = false
        rotate?.invalidate(); rotate = nil
        if engine.isRunning { engine.stop() }
        engine.inputNode.removeTap(onBus: 0)
        let total = seconds
        let url = self.url
        file = nil // closes the file
        let send = { [weak self] in
            let data = url.flatMap { try? Data(contentsOf: $0) }
            if let url { try? FileManager.default.removeItem(at: url) }
            self?.teardown()
            onDone(data, KotlinInt(int: Int32(total)))
        }
        if let r = request { request = nil; r.endAudio() }
        if pendingTasks <= 0 { send(); return }
        finish = send
        // Never wait for the recogniser longer than 15 seconds.
        DispatchQueue.main.asyncAfter(deadline: .now() + 15) { [weak self] in
            if let f = self?.finish { self?.finish = nil; f() }
        }
    }

    func cancel() {
        running = false
        rotate?.invalidate(); rotate = nil
        task?.cancel()
        if let url { try? FileManager.default.removeItem(at: url) }
        teardown()
    }

    private func teardown() {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
        observers = []
        interrupted = false
        converter = nil
        if engine.isRunning { engine.stop() }
        engine.inputNode.removeTap(onBus: 0)
        request = nil
        task = nil
        file = nil
        paused = false
        pendingTasks = 0
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
}

/// Text from a sound file (a saved meeting, a voice memo): read in 50-second parts, one after another, since Apple's
/// recogniser takes about a minute at a time. On the device when the language allows it. Calls come on its own queue.
final class FileTranscriber {
    private let queue = DispatchQueue(label: "app.takt.file-transcriber")
    private var cancelled = false
    private var task: SFSpeechRecognitionTask?

    func cancel() { queue.async { self.cancelled = true; self.task?.cancel() } }

    /// onPiece(text, second), onProgress(seconds done, seconds in all), onDone(code): 0 done, 4 no recogniser, 5 unreadable.
    func run(url: URL, recognizer: SFSpeechRecognizer, onPiece: @escaping (String, Int) -> Void,
             onProgress: @escaping (Int, Int) -> Void, onDone: @escaping (Int) -> Void) {
        queue.async {
            self.cancelled = false
            guard recognizer.isAvailable else { onDone(4); return }
            guard let file = try? AVAudioFile(forReading: url), file.length > 0 else { onDone(5); return }
            let rate = file.processingFormat.sampleRate
            let total = Int(Double(file.length) / rate)
            let step = AVAudioFramePosition(50 * rate)
            onProgress(0, total)
            self.part(file, from: 0, step: step, rate: rate, total: total, recognizer: recognizer, onPiece: onPiece, onProgress: onProgress, onDone: onDone)
        }
    }

    private func part(_ file: AVAudioFile, from start: AVAudioFramePosition, step: AVAudioFramePosition, rate: Double, total: Int,
                      recognizer: SFSpeechRecognizer, onPiece: @escaping (String, Int) -> Void,
                      onProgress: @escaping (Int, Int) -> Void, onDone: @escaping (Int) -> Void) {
        if cancelled || start >= file.length { onDone(0); return }
        let end = min(file.length, start + step)
        let r = SFSpeechAudioBufferRecognitionRequest()
        r.shouldReportPartialResults = false
        r.taskHint = .dictation
        if #available(iOS 16.0, macOS 13.0, *) { r.addsPunctuation = true }
        if recognizer.supportsOnDeviceRecognition { r.requiresOnDeviceRecognition = true }
        let at = Int(Double(start) / rate)
        var last = ""
        var finished = false
        let next = { [weak self] in
            guard let self, !finished else { return }
            finished = true
            let text = last.trimmingCharacters(in: .whitespacesAndNewlines)
            if !text.isEmpty { onPiece(text, at) }
            onProgress(min(total, Int(Double(end) / rate)), total)
            self.part(file, from: end, step: step, rate: rate, total: total, recognizer: recognizer, onPiece: onPiece, onProgress: onProgress, onDone: onDone)
        }
        task = recognizer.recognitionTask(with: r) { [weak self] result, error in
            self?.queue.async {
                if let result { last = result.bestTranscription.formattedString; if !result.isFinal && error == nil { return } }
                next()
            }
        }
        file.framePosition = start
        while file.framePosition < end && !cancelled {
            let n = AVAudioFrameCount(min(16384, end - file.framePosition))
            guard let buf = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: n),
                  (try? file.read(into: buf, frameCount: n)) != nil, buf.frameLength > 0 else { break }
            r.append(buf)
        }
        r.endAudio()
        // A part the recogniser never answers does not stop the rest.
        queue.asyncAfter(deadline: .now() + 120) { next() }
    }
}
