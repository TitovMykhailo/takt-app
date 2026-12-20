import Foundation
import Shared

/// The app's own folder in the person's iCloud: the calendar as one file, every attachment as a file of its own.
/// Works only in builds signed with the iCloud entitlement (TAKT_ICLOUD = YES, see TESTFLIGHT.md); a build from a
/// free Apple ID has none and says so. Nothing is answered before iCloud has listed the folder once, so a file that
/// is there but not downloaded yet is never mistaken for a missing one (and never written over).
final class CloudBridge: NSObject, IosCloudBridge {
    private let enabled = (Bundle.main.object(forInfoDictionaryKey: "TaktICloud") as? String) == "YES"
    private let queue = DispatchQueue(label: "app.takt.cloud")
    private let gathered = DispatchSemaphore(value: 0)
    private var folder: URL?
    private var resolved = false
    private let lock = NSLock()
    private var knownNames: Set<String> = []
    private var known: Set<String> {
        get { lock.lock(); defer { lock.unlock() }; return knownNames }
        set { lock.lock(); knownNames = newValue; lock.unlock() }
    }
    private var isGathered = false
    private var query: NSMetadataQuery?
    private var onChange: (() -> Void)?

    override init() {
        super.init()
        guard enabled else { return }
        // The container must not be looked up on the main thread: it can take a while.
        queue.async {
            let url = FileManager.default.url(forUbiquityContainerIdentifier: nil)?.appendingPathComponent("Data", isDirectory: true)
            if let url { try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true) }
            self.folder = url
            self.resolved = true
            if url != nil { DispatchQueue.main.async { self.startQuery() } }
        }
    }

    func status() -> Int32 {
        guard enabled else { return 2 }
        if FileManager.default.ubiquityIdentityToken == nil { return 1 }
        if resolved && folder == nil { return 1 }
        return 0
    }

    private func startQuery() {
        let q = NSMetadataQuery()
        q.searchScopes = [NSMetadataQueryUbiquitousDataScope]
        q.predicate = NSPredicate(format: "%K LIKE '*'", NSMetadataItemFSNameKey)
        NotificationCenter.default.addObserver(self, selector: #selector(didGather(_:)), name: .NSMetadataQueryDidFinishGathering, object: q)
        NotificationCenter.default.addObserver(self, selector: #selector(didUpdate(_:)), name: .NSMetadataQueryDidUpdate, object: q)
        query = q
        q.start()
    }

    @objc private func didGather(_ note: Notification) {
        remember()
        if !isGathered { isGathered = true; gathered.signal() }
    }

    @objc private func didUpdate(_ note: Notification) {
        remember()
        onChange?()
    }

    /// The names iCloud knows in our folder, downloaded or not.
    private func remember() {
        guard let q = query else { return }
        q.disableUpdates()
        var names = Set<String>()
        for i in 0..<q.resultCount {
            guard let item = q.result(at: i) as? NSMetadataItem,
                  let url = item.value(forAttribute: NSMetadataItemURLKey) as? URL,
                  url.deletingLastPathComponent().lastPathComponent == "Data" else { continue }
            names.insert(url.lastPathComponent)
        }
        q.enableUpdates()
        known = names
    }

    /// Waits (off the main thread) until iCloud has listed the folder once; false if it could not in time.
    private func ready() -> Bool {
        guard enabled, folder != nil else { return false }
        if isGathered { return true }
        if gathered.wait(timeout: .now() + 30) == .timedOut { return false }
        gathered.signal()
        return true
    }

    func listNames(onNames: @escaping ([String]?) -> Void) {
        queue.async {
            let names: [String]? = self.ready() ? Array(self.known) : nil
            DispatchQueue.main.async { onNames(names) }
        }
    }

    func readFile(name: String, onRead: @escaping (Data?) -> Void) {
        queue.async {
            var result: Data?
            if self.ready(), let url = self.folder?.appendingPathComponent(name) {
                try? FileManager.default.startDownloadingUbiquitousItem(at: url)
                var error: NSError?
                // A coordinated read waits for iCloud to bring the file down.
                NSFileCoordinator().coordinate(readingItemAt: url, options: [], error: &error) { u in
                    result = try? Data(contentsOf: u)
                }
            }
            DispatchQueue.main.async { onRead(result) }
        }
    }

    func writeFile(name: String, data: Data, onWritten: @escaping (KotlinBoolean) -> Void) {
        queue.async {
            var ok = false
            if self.ready(), let url = self.folder?.appendingPathComponent(name) {
                var error: NSError?
                NSFileCoordinator().coordinate(writingItemAt: url, options: .forReplacing, error: &error) { u in
                    ok = (try? data.write(to: u, options: .atomic)) != nil
                }
                if ok { self.known = self.known.union([name]) }
            }
            DispatchQueue.main.async { onWritten(KotlinBoolean(bool: ok)) }
        }
    }

    func listenChanges(onCloudChange onChange: @escaping () -> Void) {
        self.onChange = onChange
    }
}
