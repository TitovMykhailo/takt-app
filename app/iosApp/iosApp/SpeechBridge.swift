import AVFoundation
import Foundation
import Shared
import Speech

/// SFSpeechRecognizer for the app's language (ru-RU or en-US). Audio stays on the device when it supports on-device recognition;
/// otherwise Apple's service is used and the voice screen says so (`isOnDevice` is false).
/// Error codes match `SpeechErrorCode` in Kotlin: 1 denied, 2 no speech, 3 network, 4 unavailable, 5 other.
final class SpeechBridge: NSObject, IosSpeechBridge {
    private var recognizers: [String: SFSpeechRecognizer] = [:]
    private var recognizer: SFSpeechRecognizer?

    private func recognizer(for locale: String) -> SFSpeechRecognizer? {
        if let r = recognizers[locale] { return r }
        let r = SFSpeechRecognizer(locale: Locale(identifier: locale))
        recognizers[locale] = r
        return r
    }
    private let engine = AVAudioEngine()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private var finished = true
    /// Ends the recording after a pause, like the system dictation: 1.6 s after the last word, 7 s if nothing is said.
    private var silence: DispatchWorkItem?

    private func arm(after seconds: Double) {
        silence?.cancel()
        let work = DispatchWorkItem { [weak self] in self?.stop() }
        silence = work
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds, execute: work)
    }

    func isAvailable(locale: String) -> Bool { recognizer(for: locale)?.isAvailable ?? false }
    func isOnDevice(locale: String) -> Bool { recognizer(for: locale)?.supportsOnDeviceRecognition ?? false }

    func start(locale: String, onPartial: @escaping (String) -> Void, onFinal: @escaping (String) -> Void, onError: @escaping (KotlinInt) -> Void) {
        recognizer = recognizer(for: locale)
        SFSpeechRecognizer.requestAuthorization { status in
            DispatchQueue.main.async {
                guard status == .authorized else { onError(KotlinInt(int: 1)); return }
                AVAudioSession.sharedInstance().requestRecordPermission { granted in
                    DispatchQueue.main.async {
                        guard granted else { onError(KotlinInt(int: 1)); return }
                        self.begin(onPartial: onPartial, onFinal: onFinal, onError: onError)
                    }
                }
            }
        }
    }

    private func begin(onPartial: @escaping (String) -> Void, onFinal: @escaping (String) -> Void, onError: @escaping (KotlinInt) -> Void) {
        guard let recognizer, recognizer.isAvailable else { onError(KotlinInt(int: 4)); return }
        teardown()
        finished = false
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.record, mode: .measurement, options: .duckOthers)
            try session.setActive(true, options: .notifyOthersOnDeactivation)
        } catch {
            onError(KotlinInt(int: 4)); return
        }
        let request = SFSpeechAudioBufferRecognitionRequest()
        request.shouldReportPartialResults = true
        if recognizer.supportsOnDeviceRecognition { request.requiresOnDeviceRecognition = true }
        self.request = request

        let input = engine.inputNode
        let format = input.outputFormat(forBus: 0)
        input.installTap(onBus: 0, bufferSize: 1024, format: format) { buffer, _ in request.append(buffer) }
        engine.prepare()
        do { try engine.start() } catch { teardown(); onError(KotlinInt(int: 4)); return }

        var last = ""
        arm(after: 7)
        task = recognizer.recognitionTask(with: request) { [weak self] result, error in
            DispatchQueue.main.async {
                guard let self, !self.finished else { return }
                if let result {
                    last = result.bestTranscription.formattedString
                    if result.isFinal {
                        self.finished = true
                        self.teardown()
                        onFinal(last)
                    } else {
                        onPartial(last)
                        self.arm(after: 1.6)
                    }
                } else if let error {
                    self.finished = true
                    self.teardown()
                    if !last.isEmpty { onFinal(last); return }
                    let code = (error as NSError).code
                    // 1110: no speech detected; 1700/1101: service or network errors.
                    onError(KotlinInt(int: code == 1110 ? 2 : (code == 1700 || code == 1101 ? 3 : 5)))
                }
            }
        }
    }

    /// Ends the audio; the final result arrives through the task callback.
    func stop() {
        if engine.isRunning {
            engine.stop()
            engine.inputNode.removeTap(onBus: 0)
        }
        request?.endAudio()
    }

    func cancel() {
        finished = true
        task?.cancel()
        teardown()
    }

    private func teardown() {
        silence?.cancel()
        silence = nil
        if engine.isRunning { engine.stop() }
        engine.inputNode.removeTap(onBus: 0)
        request = nil
        task = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
}
