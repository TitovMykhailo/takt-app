// Does Apple's own TLS stack (the one the iPhone app uses through URLSession) trust a server, and if not, why?
// swift app/server/tools/apple_trust.swift https://takt-api.austriaeast.cloudapp.azure.com/health https://letsencrypt.org
// Prints the chain the server sent and the exact reason SecTrust gives; exits 1 when any address is not trusted.
import Foundation
import Security

final class Probe: NSObject, URLSessionDelegate {
    var report = ""
    func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        guard let trust = challenge.protectionSpace.serverTrust else { completionHandler(.performDefaultHandling, nil); return }
        let chain = (SecTrustCopyCertificateChain(trust) as? [SecCertificate]) ?? []
        for (i, c) in chain.enumerated() { report += "  \(i) \(SecCertificateCopySubjectSummary(c) as String? ?? "?")\n" }
        var error: CFError?
        let ok = SecTrustEvaluateWithError(trust, &error)
        report += ok ? "  SecTrust: trusted\n" : "  SecTrust: NOT trusted — \(error.map { CFErrorCopyDescription($0) as String } ?? "?")\n"
        if let r = SecTrustCopyResult(trust) as? [String: Any] { report += "  details: \(r)\n" }
        completionHandler(.performDefaultHandling, nil)  // the system decides, exactly as in the app
    }
}

var failed = false
for arg in CommandLine.arguments.dropFirst() {
    guard let url = URL(string: arg) else { continue }
    let probe = Probe()
    let session = URLSession(configuration: .ephemeral, delegate: probe, delegateQueue: nil)
    let done = DispatchSemaphore(value: 0)
    var line = ""
    session.dataTask(with: url) { _, response, error in
        if let error = error { line = "FAILED: \(error.localizedDescription)"; failed = true }
        else { line = "HTTP \((response as? HTTPURLResponse)?.statusCode ?? 0)" }
        done.signal()
    }.resume()
    _ = done.wait(timeout: .now() + 30)
    print("\(arg)\n\(probe.report)  URLSession: \(line)\n")
}
exit(failed ? 1 : 0)
