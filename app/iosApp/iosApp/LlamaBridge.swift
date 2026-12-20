import Foundation
import UIKit
import Shared
#if canImport(llama)
import llama
#endif

/// The AI on the phone: llama.cpp with Qwen 2.5 (1.5B, Apache 2.0), which reads Russian and Ukrainian —
/// Apple's own model reads neither. The model (about 1.1 GB) is downloaded once from Hugging Face into
/// Application Support (not backed up), then everything runs on the phone without the internet.
/// Phones with less than ~6 GB of memory (older iPhones) keep the rules: the app says so.
final class LlamaBridge: NSObject, IosPhoneAiBridge, URLSessionDownloadDelegate {
    static let fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf"
    static let source = URL(string: "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf")!
    static let expectedMB: Int32 = 1120

    private var session: URLSession!
    private var task: URLSessionDownloadTask?
    private var onProgress: ((KotlinDouble) -> Void)?
    private var onDone: ((String?) -> Void)?
    private let engine = LlamaEngine()

    override init() {
        super.init()
        // A background session keeps downloading when the app is in the background.
        let cfg = URLSessionConfiguration.background(withIdentifier: "app.takt.model")
        cfg.isDiscretionary = false
        // 1.1 GB: only over Wi-Fi and not in Low Data Mode; on mobile data the download waits for Wi-Fi.
        cfg.allowsExpensiveNetworkAccess = false
        cfg.allowsConstrainedNetworkAccess = false
        cfg.sessionSendsLaunchEvents = true
        session = URLSession(configuration: cfg, delegate: self, delegateQueue: .main)
        // A download started before the app was closed goes on.
        session.getAllTasks { tasks in
            DispatchQueue.main.async { self.task = tasks.compactMap { $0 as? URLSessionDownloadTask }.first }
        }
        NotificationCenter.default.addObserver(forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: .main) { [weak self] _ in
            self?.engine.unload()
        }
    }

    static var modelURL: URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Models", isDirectory: true)
        return dir.appendingPathComponent(fileName)
    }

    func unsupportedReason() -> String? {
        #if canImport(llama)
        if ProcessInfo.processInfo.physicalMemory < 5_000_000_000 {
            return "Этому iPhone не хватает памяти для ИИ на телефоне. Фразы разбирают правила, итоги встреч — правила или облачный ИИ."
        }
        return nil
        #else
        return "ИИ на телефоне работает на настоящем iPhone, а не в симуляторе."
        #endif
    }

    func isDownloaded() -> Bool { FileManager.default.fileExists(atPath: Self.modelURL.path) }

    func megabytes() -> Int32 { Self.expectedMB }

    func download(onProgress: @escaping (KotlinDouble) -> Void, onFinished onDone: @escaping (String?) -> Void) {
        self.onProgress = onProgress
        self.onDone = onDone
        if task != nil { return } // already downloading: the callbacks now follow it
        let t = session.downloadTask(with: Self.source)
        task = t
        t.resume()
    }

    func cancel() {
        onProgress = nil
        onDone = nil
        task?.cancel()
        task = nil
    }

    func remove() {
        engine.unload()
        try? FileManager.default.removeItem(at: Self.modelURL)
    }

    func complete(system: String, prompt: String, maxTokens: Int32, json: Bool, onDone: @escaping (String?, String?) -> Void) {
        guard isDownloaded(), unsupportedReason() == nil else { onDone(nil, "unavailable"); return }
        // iOS does not allow GPU work in the background (a meeting recorded with the screen locked):
        // the notes of that part are written when the app is open again.
        guard UIApplication.shared.applicationState != .background else { onDone(nil, "background"); return }
        engine.run(path: Self.modelURL.path, system: system, prompt: prompt, maxTokens: Int(maxTokens), json: json, done: onDone)
    }

    // MARK: download

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData bytesWritten: Int64, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        let total = totalBytesExpectedToWrite > 0 ? Double(totalBytesExpectedToWrite) : Double(Self.expectedMB) * 1_000_000
        onProgress?(KotlinDouble(double: min(1, Double(totalBytesWritten) / total)))
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        // The file must be moved before this method returns.
        finish(Self.install(from: location, response: downloadTask.response))
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let error else { return } // success is reported by didFinishDownloadingTo
        if (error as NSError).code == NSURLErrorCancelled { self.task = nil; return }
        finish("Модель не скачалась. Проверь интернет и попробуй ещё раз.")
    }

    private func finish(_ error: String?) {
        task = nil
        let done = onDone
        onDone = nil
        onProgress = nil
        done?(error)
    }

    private static func install(from location: URL, response: URLResponse?) -> String? {
        if let http = response as? HTTPURLResponse, !(200...299).contains(http.statusCode) {
            return "Модель не скачалась. Попробуй ещё раз позже."
        }
        let fm = FileManager.default
        let size = (try? fm.attributesOfItem(atPath: location.path)[.size] as? NSNumber)?.int64Value ?? 0
        // A GGUF file starts with "GGUF"; anything else (an error page) is thrown away.
        let head = (try? FileHandle(forReadingFrom: location))?.readData(ofLength: 4)
        guard size > 500_000_000, head == Data("GGUF".utf8) else {
            return "Скачался не тот файл. Попробуй ещё раз позже."
        }
        do {
            var dir = modelURL.deletingLastPathComponent()
            try fm.createDirectory(at: dir, withIntermediateDirectories: true)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? dir.setResourceValues(values)
            if fm.fileExists(atPath: modelURL.path) { try fm.removeItem(at: modelURL) }
            try fm.moveItem(at: location, to: modelURL)
            return nil
        } catch {
            return "Не хватило места для модели. Освободи около полутора гигабайт."
        }
    }
}

enum LlamaError: Error { case unavailable, load, context, decode, tooLong }

#if canImport(llama)
/// One model in memory at a time, one answer at a time, on its own queue. The model leaves memory after
/// 90 seconds without work or on a memory warning.
final class LlamaEngine {
    private let queue = DispatchQueue(label: "app.takt.llama", qos: .userInitiated)
    private var model: OpaquePointer?
    private var idle: DispatchWorkItem?
    private static var backendReady = false
    private static let maxContext = 8192

    func run(path: String, system: String, prompt: String, maxTokens: Int, json: Bool, done: @escaping (String?, String?) -> Void) {
        queue.async {
            self.idle?.cancel()
            let result: Result<String, Error>
            do { result = .success(try self.generate(path: path, system: system, prompt: prompt, maxTokens: maxTokens, json: json)) }
            catch { result = .failure(error) }
            self.scheduleUnload()
            DispatchQueue.main.async {
                switch result {
                case .success(let text): done(text, nil)
                case .failure(let error): done(nil, String(describing: error))
                }
            }
        }
    }

    func unload() {
        queue.async {
            self.idle?.cancel()
            self.freeModel()
        }
    }

    private func freeModel() {
        if let m = model { llama_model_free(m) }
        model = nil
    }

    private func scheduleUnload() {
        let item = DispatchWorkItem { [weak self] in self?.freeModel() }
        idle = item
        queue.asyncAfter(deadline: .now() + 90, execute: item)
    }

    private func generate(path: String, system: String, prompt: String, maxTokens: Int, json: Bool) throws -> String {
        if !Self.backendReady {
            llama_backend_init()
            Self.backendReady = true
        }
        if model == nil {
            var mp = llama_model_default_params()
            mp.n_gpu_layers = 99 // everything on the GPU (Metal)
            guard let m = llama_model_load_from_file(path, mp) else { throw LlamaError.load }
            model = m
        }
        guard let model else { throw LlamaError.load }
        let vocab = llama_model_get_vocab(model)

        // Qwen's chat format (ChatML).
        let text = "<|im_start|>system\n\(system)<|im_end|>\n<|im_start|>user\n\(prompt)<|im_end|>\n<|im_start|>assistant\n"
        var tokens = tokenize(vocab, text)
        guard !tokens.isEmpty, tokens.count + maxTokens + 16 <= Self.maxContext else { throw LlamaError.tooLong }

        var cp = llama_context_default_params()
        cp.n_ctx = UInt32(tokens.count + maxTokens + 16)
        cp.n_batch = 512
        cp.n_ubatch = 512
        let threads = Int32(max(2, min(4, ProcessInfo.processInfo.activeProcessorCount - 2)))
        cp.n_threads = threads
        cp.n_threads_batch = threads
        guard let ctx = llama_init_from_model(model, cp) else { throw LlamaError.context }
        defer { llama_free(ctx) }

        // The prompt, 512 tokens at a time.
        var start = 0
        while start < tokens.count {
            let n = min(512, tokens.count - start)
            let rc = tokens.withUnsafeMutableBufferPointer { buf in
                llama_decode(ctx, llama_batch_get_one(buf.baseAddress! + start, Int32(n)))
            }
            if rc != 0 { throw LlamaError.decode }
            start += n
        }

        guard let chain = llama_sampler_chain_init(llama_sampler_chain_default_params()) else { throw LlamaError.context }
        defer { llama_sampler_free(chain) }
        if json {
            // The model can only write a JSON object: the reply always parses.
            guard let grammar = llama_sampler_init_grammar(vocab, Self.jsonGrammar, "root") else { throw LlamaError.context }
            llama_sampler_chain_add(chain, grammar)
        }
        llama_sampler_chain_add(chain, llama_sampler_init_temp(0.3))
        llama_sampler_chain_add(chain, llama_sampler_init_top_p(0.9, 1))
        llama_sampler_chain_add(chain, llama_sampler_init_dist(UInt32.random(in: 1...UInt32.max)))

        var bytes = [UInt8]()
        var piece = [CChar](repeating: 0, count: 256)
        for _ in 0..<maxTokens {
            var token = llama_sampler_sample(chain, ctx, -1)
            if llama_vocab_is_eog(vocab, token) { break }
            let n = llama_token_to_piece(vocab, token, &piece, Int32(piece.count), 0, false)
            if n > 0 { bytes.append(contentsOf: piece[0..<Int(n)].map { UInt8(bitPattern: $0) }) }
            let rc = withUnsafeMutablePointer(to: &token) { llama_decode(ctx, llama_batch_get_one($0, 1)) }
            if rc != 0 { break }
        }
        // Cyrillic letters span several tokens: the bytes are joined first, then read as UTF-8.
        return String(decoding: bytes, as: UTF8.self)
    }

    private func tokenize(_ vocab: OpaquePointer?, _ text: String) -> [llama_token] {
        let utf8 = Array(text.utf8CString)
        let length = Int32(utf8.count - 1)
        var tokens = [llama_token](repeating: 0, count: Int(length) + 16)
        var n = llama_tokenize(vocab, utf8, length, &tokens, Int32(tokens.count), true, true)
        if n < 0 {
            tokens = [llama_token](repeating: 0, count: Int(-n))
            n = llama_tokenize(vocab, utf8, length, &tokens, Int32(tokens.count), true, true)
        }
        return Array(tokens.prefix(Int(max(0, n))))
    }

    /// llama.cpp's grammars/json.gbnf.
    private static let jsonGrammar = #"""
root   ::= object
value  ::= object | array | string | number | ("true" | "false" | "null") ws

object ::=
  "{" ws (
            string ":" ws value
    ("," ws string ":" ws value)*
  )? "}" ws

array  ::=
  "[" ws (
            value
    ("," ws value)*
  )? "]" ws

string ::=
  "\"" (
    [^"\\\x7F\x00-\x1F] |
    "\\" (["\\bfnrt] | "u" [0-9a-fA-F]{4})
  )* "\"" ws

number ::= ("-"? ([0-9] | [1-9] [0-9]{0,15})) ("." [0-9]+)? ([eE] [-+]? [0-9] [1-9]{0,15})? ws

ws ::= | " " | "\n" [ \t]{0,20}
"""#
}
#else
/// The simulator has no llama.cpp.
final class LlamaEngine {
    func run(path: String, system: String, prompt: String, maxTokens: Int, json: Bool, done: @escaping (String?, String?) -> Void) {
        done(nil, "unavailable")
    }
    func unload() {}
}
#endif
