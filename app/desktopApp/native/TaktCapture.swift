// takt-capture: records a call on a Mac for Takt (macOS 13+).
// The sound of the computer (Zoom, Meet, Telegram: the other side) comes through ScreenCaptureKit, the person's own
// voice through the microphone. Each source has its own speech recogniser, so two voices never garble each other;
// both are mixed into one .m4a. Takt (the JVM app) starts this program and talks to it in lines:
//   stdin:  pause | resume | stop
//   stdout: JSON, one object a line: started, partial, piece, level, audio, error, done.
// `takt-capture --file <locale> <path>` turns a sound file into text instead (piece, progress, error, done);
// `takt-capture --play <path>` plays a recording (loaded, pos; input: play <s> <rate> | pause | close).
// Build: swiftc -O -target arm64-apple-macos13.0 -o takt-capture TaktCapture.swift
import AVFoundation
import CoreMedia
import Foundation
import ScreenCaptureKit
import Speech

private let emitLock = NSLock()

/// One JSON object a line; several threads write, so one line at a time.
func emit(_ object: [String: Any]) {
    guard let data = try? JSONSerialization.data(withJSONObject: object), let line = String(data: data, encoding: .utf8) else { return }
    emitLock.lock()
    FileHandle.standardOutput.write((line + "\n").data(using: .utf8)!)
    emitLock.unlock()
}

/// The clock of the recording: seconds of sound, pauses excluded.
final class Clock {
    private var started = Date()
    private var pausedAt: Date?
    private var pausedTotal: TimeInterval = 0
    private let lock = NSLock()
    var paused: Bool { lock.lock(); defer { lock.unlock() }; return pausedAt != nil }
    func pause() { lock.lock(); if pausedAt == nil { pausedAt = Date() }; lock.unlock() }
    func resume() { lock.lock(); if let p = pausedAt { pausedTotal += Date().timeIntervalSince(p); pausedAt = nil }; lock.unlock() }
    var seconds: Int {
        lock.lock(); defer { lock.unlock() }
        let now = pausedAt ?? Date()
        return max(0, Int(now.timeIntervalSince(started) - pausedTotal))
    }
}

/// One voice → text, in requests of about 50 seconds (Apple's limit is about a minute).
final class Listener {
    private let recognizer: SFSpeechRecognizer
    private let clock: Clock
    private let lock = NSLock()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private var startedAt = 0
    private var timer: Timer?
    private(set) var pending = 0

    init?(locale: String, clock: Clock) {
        guard let r = SFSpeechRecognizer(locale: Locale(identifier: locale)), r.isAvailable else { return nil }
        recognizer = r
        self.clock = clock
    }

    func start() {
        next()
        let t = Timer(timeInterval: 50, repeats: true) { [weak self] _ in self?.next() }
        RunLoop.main.add(t, forMode: .common)
        timer = t
    }

    func append(_ buffer: AVAudioPCMBuffer) {
        lock.lock(); let r = request; lock.unlock()
        r?.append(buffer)
    }

    /// Ends the current request (its text arrives as a piece) and opens a new one.
    func next() {
        lock.lock()
        let old = request
        let r = SFSpeechAudioBufferRecognitionRequest()
        r.shouldReportPartialResults = true
        if recognizer.supportsOnDeviceRecognition { r.requiresOnDeviceRecognition = true }
        request = r
        lock.unlock()
        old?.endAudio()
        let at = clock.seconds
        startedAt = at
        DispatchQueue.main.async { self.pending += 1 }
        var sent = false
        var counted = false
        task = recognizer.recognitionTask(with: r) { result, error in
            if let result {
                let text = result.bestTranscription.formattedString
                if result.isFinal {
                    if !sent, !text.trimmingCharacters(in: .whitespaces).isEmpty { emit(["e": "piece", "at": at, "t": text]) }
                    sent = true
                } else {
                    emit(["e": "partial", "t": text])
                }
            }
            if error != nil || result?.isFinal == true {
                DispatchQueue.main.async { if !counted { counted = true; self.pending -= 1 } }
            }
        }
    }

    func stop() {
        timer?.invalidate()
        lock.lock(); let r = request; request = nil; lock.unlock()
        r?.endAudio()
    }
}

/// Both voices mixed into one file: 16 kHz mono AAC. The shorter side is filled with silence.
final class Mixer {
    let format = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: 16000, channels: 1, interleaved: false)!
    private var file: AVAudioFile?
    private var a: [Float] = []
    private var b: [Float] = []
    private let lock = NSLock()
    private var converters: [String: AVAudioConverter] = [:]
    let url: URL
    private(set) var frames = 0

    init(url: URL) throws {
        self.url = url
        let settings: [String: Any] = [AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 16000, AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 32000]
        file = try AVAudioFile(forWriting: url, settings: settings, commonFormat: .pcmFormatFloat32, interleaved: false)
    }

    /// [side] 0 is the computer, 1 the microphone.
    func add(_ buffer: AVAudioPCMBuffer, side: Int) {
        guard let samples = convert(buffer, key: "\(side)") else { return }
        lock.lock()
        if side == 0 { a += samples } else { b += samples }
        let n = max(a.count, b.count)
        if n >= 16000 { flush(n) }
        lock.unlock()
    }

    private func flush(_ n: Int) {
        guard n > 0, let out = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(n)), let dst = out.floatChannelData?[0] else { return }
        for i in 0..<n {
            let x = (i < a.count ? a[i] : 0) + (i < b.count ? b[i] : 0)
            dst[i] = max(-1, min(1, x))
        }
        out.frameLength = AVAudioFrameCount(n)
        a.removeFirst(min(n, a.count)); b.removeFirst(min(n, b.count))
        try? file?.write(from: out)
        frames += n
    }

    func close() {
        lock.lock()
        flush(max(a.count, b.count))
        file = nil
        lock.unlock()
    }

    private func convert(_ buffer: AVAudioPCMBuffer, key: String) -> [Float]? {
        let from = buffer.format
        var conv = converters[key]
        if conv == nil || conv?.inputFormat != from { conv = AVAudioConverter(from: from, to: format); converters[key] = conv }
        guard let conv else { return nil }
        let capacity = AVAudioFrameCount(Double(buffer.frameLength) * 16000 / from.sampleRate) + 32
        guard let out = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: capacity) else { return nil }
        var given = false
        var error: NSError?
        conv.convert(to: out, error: &error) { _, status in
            if given { status.pointee = .noDataNow; return nil }
            given = true
            status.pointee = .haveData
            return buffer
        }
        guard error == nil, let p = out.floatChannelData?[0] else { return nil }
        return Array(UnsafeBufferPointer(start: p, count: Int(out.frameLength)))
    }
}

@available(macOS 13.0, *)
final class Capture: NSObject, SCStreamOutput, SCStreamDelegate {
    let clock = Clock()
    let mixer: Mixer
    let system: Listener
    let voice: Listener
    private var stream: SCStream?
    private let engine = AVAudioEngine()
    private let queue = DispatchQueue(label: "app.takt.capture")
    private var lastLevel = Date.distantPast

    init(locale: String, out: URL) throws {
        guard let s = Listener(locale: locale, clock: clock), let v = Listener(locale: locale, clock: clock) else { throw NSError(domain: "takt", code: 4) }
        system = s; voice = v
        mixer = try Mixer(url: out)
    }

    func start() async throws {
        let content = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: true)
        guard let display = content.displays.first else { throw NSError(domain: "takt", code: 4) }
        let filter = SCContentFilter(display: display, excludingApplications: [], exceptingWindows: [])
        let config = SCStreamConfiguration()
        config.capturesAudio = true
        config.excludesCurrentProcessAudio = true
        config.sampleRate = 48000
        config.channelCount = 1
        // Sound only: the smallest picture, rarely.
        config.width = 2; config.height = 2
        config.minimumFrameInterval = CMTime(value: 1, timescale: 1)
        let s = SCStream(filter: filter, configuration: config, delegate: self)
        try s.addStreamOutput(self, type: .audio, sampleHandlerQueue: queue)
        try await s.startCapture()
        stream = s

        let input = engine.inputNode
        input.installTap(onBus: 0, bufferSize: 4096, format: input.outputFormat(forBus: 0)) { [weak self] buffer, _ in
            guard let self, !self.clock.paused else { return }
            self.voice.append(buffer)
            self.mixer.add(buffer, side: 1)
            self.level(buffer)
        }
        try engine.start()
        await MainActor.run { system.start(); voice.start() }
        emit(["e": "started"])
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sample: CMSampleBuffer, of type: SCStreamOutputType) {
        guard type == .audio, !clock.paused, let buffer = Capture.pcm(sample) else { return }
        system.append(buffer)
        mixer.add(buffer, side: 0)
        level(buffer)
    }

    func stream(_ stream: SCStream, didStopWithError error: Error) {
        emit(["e": "error", "code": 4])
    }

    private func level(_ buffer: AVAudioPCMBuffer) {
        guard Date().timeIntervalSince(lastLevel) > 0.15, let p = buffer.floatChannelData?[0], buffer.frameLength > 0 else { return }
        lastLevel = Date()
        var sum: Float = 0
        for i in 0..<Int(buffer.frameLength) { sum += p[i] * p[i] }
        let rms = sqrt(sum / Float(buffer.frameLength))
        emit(["e": "level", "v": min(1, rms * 8)])
    }

    static func pcm(_ sample: CMSampleBuffer) -> AVAudioPCMBuffer? {
        guard let desc = sample.formatDescription, let asbd = desc.audioStreamBasicDescription else { return nil }
        var basic = asbd
        guard let format = AVAudioFormat(streamDescription: &basic) else { return nil }
        let frames = AVAudioFrameCount(sample.numSamples)
        guard frames > 0, let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: frames) else { return nil }
        buffer.frameLength = frames
        let status = CMSampleBufferCopyPCMDataIntoAudioBufferList(sample, at: 0, frameCount: Int32(frames), into: buffer.mutableAudioBufferList)
        return status == noErr ? buffer : nil
    }

    func pause() { clock.pause(); system.next(); voice.next() }
    func resume() { clock.resume() }

    func stop() async {
        engine.inputNode.removeTap(onBus: 0)
        engine.stop()
        try? await stream?.stopCapture()
        system.stop(); voice.stop()
        // The last words still come in for a few seconds.
        for _ in 0..<40 where system.pending + voice.pending > 0 { try? await Task.sleep(nanoseconds: 250_000_000) }
        mixer.close()
        emit(["e": "audio", "path": mixer.url.path, "s": mixer.frames / 16000])
        emit(["e": "done"])
    }
}

@available(macOS 13.0, *)
func run(locale: String, out: URL) async {
    let speech: SFSpeechRecognizerAuthorizationStatus = await withCheckedContinuation { c in SFSpeechRecognizer.requestAuthorization { c.resume(returning: $0) } }
    guard speech == .authorized else { emit(["e": "error", "code": 1]); emit(["e": "done"]); exit(0) }
    let mic = await AVCaptureDevice.requestAccess(for: .audio)
    guard mic else { emit(["e": "error", "code": 1]); emit(["e": "done"]); exit(0) }
    let capture: Capture
    do {
        capture = try Capture(locale: locale, out: out)
        try await capture.start()
    } catch {
        // No screen recording permission is the usual reason.
        emit(["e": "error", "code": (error as NSError).code == 4 ? 4 : 3]); emit(["e": "done"]); exit(0)
    }
    while let line = readLine() {
        switch line.trimmingCharacters(in: .whitespaces) {
        case "pause": capture.pause()
        case "resume": capture.resume()
        case "stop": await capture.stop(); exit(0)
        default: break
        }
    }
    await capture.stop()
    exit(0)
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

/// `--file <locale> <sound file>`: a saved recording or a voice memo to text; prints piece, progress, error, done.
func transcribe(locale: String, path: String) {
    SFSpeechRecognizer.requestAuthorization { status in
        guard status == .authorized else { emit(["e": "error", "code": 1]); emit(["e": "done"]); exit(0) }
        guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: locale)) else { emit(["e": "error", "code": 4]); emit(["e": "done"]); exit(0) }
        let job = FileTranscriber()
        job.run(url: URL(fileURLWithPath: path), recognizer: recognizer,
            onPiece: { text, at in emit(["e": "piece", "at": at, "t": text]) },
            onProgress: { done, total in emit(["e": "progress", "done": done, "total": total]) },
            onDone: { code in
                if code != 0 { emit(["e": "error", "code": code]) }
                emit(["e": "done"]); exit(0)
            })
        // «stop» on the input ends it early.
        DispatchQueue.global().async { while let line = readLine() { if line.trimmingCharacters(in: .whitespaces) == "stop" { job.cancel() } } }
    }
}

/// `--play <sound file>`: the meeting player. Prints loaded (length) or error, then pos every 0.2 s;
/// takes «play <second> <rate>», «pause», «close» on its input.
func play(path: String) {
    guard let player = try? AVAudioPlayer(contentsOf: URL(fileURLWithPath: path)) else { emit(["e": "error", "code": 5]); emit(["e": "done"]); exit(0) }
    player.enableRate = true
    player.prepareToPlay()
    emit(["e": "loaded", "d": player.duration])
    let t = Timer(timeInterval: 0.2, repeats: true) { _ in emit(["e": "pos", "t": player.currentTime, "on": player.isPlaying]) }
    RunLoop.main.add(t, forMode: .common)
    DispatchQueue.global().async {
        while let line = readLine() {
            let parts = line.split(separator: " ")
            DispatchQueue.main.async {
                switch parts.first.map(String.init) ?? "" {
                case "play":
                    if parts.count >= 3, let at = Double(parts[1]), let rate = Float(parts[2]) {
                        player.currentTime = max(0, min(at, player.duration)); player.rate = rate
                    }
                    player.play()
                case "pause": player.pause()
                case "close": player.stop(); emit(["e": "done"]); exit(0)
                default: break
                }
            }
        }
        DispatchQueue.main.async { exit(0) }
    }
}

let args = CommandLine.arguments
if args.count >= 3 && args[1] == "--play" {
    play(path: args[2])
    RunLoop.main.run()
}
if args.count >= 4 && args[1] == "--file" {
    transcribe(locale: args[2], path: args[3])
    RunLoop.main.run()
}
guard args.count >= 3 else { FileHandle.standardError.write("usage: takt-capture <locale> <out.m4a> | --file <locale> <in>\n".data(using: .utf8)!); exit(2) }
if #available(macOS 13.0, *) {
    Task { await run(locale: args[1], out: URL(fileURLWithPath: args[2])) }
    RunLoop.main.run()
} else {
    emit(["e": "error", "code": 4]); emit(["e": "done"])
}
