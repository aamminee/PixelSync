import Network
import Photos
import SwiftUI

struct FolderCount: Identifiable {
    let name: String
    let count: Int?
    var id: String { name }
}

@MainActor
final class SyncModel: ObservableObject {
    enum Phase { case setup, searching, checking, ready, sending, failed }

    @Published var phase: Phase = .setup
    @Published var message = ""
    @Published var current = ""
    @Published var done = 0
    @Published var total = 0
    @Published var onPixel = 0
    @Published var waitingOnPixel = 0
    @Published var folders: [FolderCount] = []
    @Published private(set) var selected: [Item] = []
    @Published var code = UserDefaults.standard.string(forKey: "code") ?? ""
    @Published var cleanup: [Removable]? // non-nil shows the delete sheet
    @Published var askDelete: Bool = SyncModel.flag("askDelete", true) { didSet { UserDefaults.standard.set(askDelete, forKey: "askDelete") } }
    @Published var lastSync = UserDefaults.standard.object(forKey: "lastSync") as? Date

    @Published var filter: Filter = Filter.load() { didSet { filter.save(); apply() } }
    @Published var autoSend: Bool = SyncModel.flag("autoSend", true) { didSet { UserDefaults.standard.set(autoSend, forKey: "autoSend") } }
    @Published var autoReceive: Bool = SyncModel.flag("autoReceive", false) { didSet { UserDefaults.standard.set(autoReceive, forKey: "autoReceive") } }

    private var fresh: [Item] = [] // not on the Pixel yet
    private var library: [Item] = []
    private var wantCleanup = false
    private var cleanupScope: Set<String>? // nil means everything already sent
    private var browser: NWBrowser?
    private var link: Link?
    private var task: Task<Void, Never>?
    private var wantScan = false
    private var wantSend = false
    private var wantReceive = false
    private var stopRequested = false
    private var receiveFailed = false

    var paired: Bool { !code.isEmpty }
    var connected: Bool { phase == .checking || phase == .ready || phase == .sending }

    private static func flag(_ key: String, _ fallback: Bool) -> Bool {
        UserDefaults.standard.object(forKey: key) as? Bool ?? fallback
    }

    func pair(_ text: String) {
        code = text.uppercased()
        UserDefaults.standard.set(code, forKey: "code")
        start()
    }

    func unpair() {
        stop()
        code = ""
        UserDefaults.standard.removeObject(forKey: "code")
        phase = .setup
    }

    func send() { wantSend = true }
    func stopSending() { stopRequested = true }
    func receiveNow() { receiveFailed = false; wantReceive = true }
    func rescan() { wantScan = true }

    func freeUpSpace() {
        cleanupScope = nil
        wantCleanup = true
    }

    /// iOS asks once more before anything is removed.
    func delete(_ chosen: [Removable]) async {
        let assets = chosen.map(\.asset)
        do {
            try await PHPhotoLibrary.shared().performChanges {
                PHAssetChangeRequest.deleteAssets(assets as NSArray)
            }
            cleanup = nil
            message = "Moved \(assets.count) to Recently Deleted"
            wantScan = true
        } catch {
            cleanup = nil
            message = "Nothing was deleted"
        }
    }

    private func apply() { selected = fresh.filter { filter.matches($0) } }

    func start() {
        guard paired else { return }
        stop()
        phase = .searching
        message = "Open PixSync on your Pixel"
        UIApplication.shared.isIdleTimerDisabled = true
        task = Task {
            let access = await PHPhotoLibrary.requestAuthorization(for: .readWrite)
            guard access == .authorized || access == .limited else {
                phase = .failed
                message = "Allow Photos access in Settings → PixSync"
                return
            }
            find()
        }
    }

    func stop() {
        task?.cancel()
        task = nil
        browser?.cancel()
        browser = nil
        link?.close()
        link = nil
        wantSend = false
        wantCleanup = false
        cleanup = nil
        wantReceive = false
        stopRequested = false
        receiveFailed = false
        waitingOnPixel = 0
        UIApplication.shared.isIdleTimerDisabled = false
    }

    private func find() {
        let browser = NWBrowser(for: .bonjour(type: "_pixsync._tcp", domain: nil), using: .tcp)
        self.browser = browser
        browser.browseResultsChangedHandler = { [weak self] results, _ in
            guard let endpoint = results.first?.endpoint else { return }
            Task { @MainActor [weak self] in
                guard let self, self.browser === browser else { return }
                browser.cancel()
                self.browser = nil
                self.task = Task { await self.run(endpoint) }
            }
        }
        browser.start(queue: .main)
    }

    /// One loop owns the connection, so messages never overlap.
    private func run(_ endpoint: NWEndpoint) async {
        let link = Link(endpoint: endpoint)
        self.link = link
        do {
            try await link.open(code: code)
            try await link.send(["type": "hello", "name": UIDevice.current.name])
            _ = try await link.message()
            try await scan(link)
            if autoSend { wantSend = true }
            var tick = 0
            while !Task.isCancelled {
                if wantScan { wantScan = false; try await scan(link) }
                if wantSend { wantSend = false; try await push(link) }
                if wantCleanup { wantCleanup = false; try await offerCleanup(link) }
                if tick % 8 == 0 {
                    try await link.send(["type": "peek"])
                    waitingOnPixel = try await link.message()["count"] as? Int ?? 0
                    if waitingOnPixel == 0 { receiveFailed = false }
                }
                if wantReceive || (autoReceive && waitingOnPixel > 0 && !receiveFailed) {
                    wantReceive = false
                    try await pull(link)
                    tick = -1
                }
                tick += 1
                try await Task.sleep(nanoseconds: 400_000_000)
            }
        } catch {
            if Task.isCancelled { return }
            link.close()
            phase = .failed
            message = error.localizedDescription
        }
    }

    private func scan(_ link: Link) async throws {
        phase = .checking
        message = "Looking for new items"
        let skip = Set(UserDefaults.standard.stringArray(forKey: "fromPixel") ?? [])
        let items = await Task.detached { Library.scan(skip: skip) }.value

        var needed: [Item] = []
        for start in stride(from: 0, to: items.count, by: 500) {
            let batch = Array(items[start..<min(start + 500, items.count)])
            try await link.send(["type": "have", "ids": batch.map(\.id)])
            let reply = try await link.message()
            let ids = Set(reply["ids"] as? [String] ?? [])
            needed += batch.filter { ids.contains($0.id) }
        }
        var counts: [String: Int] = [:]
        for item in items { counts[Library.group(item), default: 0] += 1 }
        folders = counts.map { FolderCount(name: $0.key, count: $0.value) }.sorted { ($0.count ?? 0) > ($1.count ?? 0) }
        fresh = needed
        library = items
        onPixel = items.count - needed.count
        apply()
        phase = .ready
        message = needed.isEmpty ? "Everything is on your Pixel" : "Ready when you are"
        try await link.send(["type": "ready", "new": needed.count])
    }

    private func push(_ link: Link) async throws {
        let queue = selected
        guard !queue.isEmpty else { return }
        stopRequested = false
        phase = .sending
        message = "Sending to Pixel"
        done = 0
        total = queue.count
        try await link.send(["type": "plan", "total": total])

        // Only needed when exactly one of Camera / Downloads is switched off.
        let split = filter.excluded.contains(Library.camera) != filter.excluded.contains(Library.downloads)
        var sent = Set<String>()
        var failed = 0
        for item in queue {
            try Task.checkCancellation()
            if stopRequested { break }
            current = Library.fileName(item)
            let payload: Outgoing
            do { payload = try await Library.export(item) } catch { failed += 1; continue }
            defer { for url in payload.files { try? FileManager.default.removeItem(at: url) } }
            let folder = await Library.folder(for: item, name: payload.name, file: payload.files[0])
            if split && Library.group(item) == Library.mixed {
                let group = folder == "DCIM/Camera" ? Library.camera : Library.downloads
                if filter.excluded.contains(group) { total -= 1; continue }
            }
            let sizes = try payload.files.map {
                (try FileManager.default.attributesOfItem(atPath: $0.path)[.size] as? NSNumber)?.int64Value ?? 0
            }
            var header: [String: Any] = [
                "type": "file", "id": item.id, "name": payload.name, "folder": folder,
                "kind": item.isVideo ? "video" : "image", "size": sizes.reduce(0, +),
                "taken": Int64((item.asset.creationDate?.timeIntervalSince1970 ?? 0) * 1000),
            ]
            if let mime = payload.motionMime {
                header["motion"] = sizes[1]
                header["motionMime"] = mime
            }
            try await link.send(header)
            for url in payload.files {
                let handle = try FileHandle(forReadingFrom: url)
                defer { try? handle.close() }
                while let chunk = try handle.read(upToCount: 256 * 1024), !chunk.isEmpty {
                    try await link.write(type: 1, chunk)
                }
            }
            try await link.send(["type": "end"])
            if try await link.message()["type"] as? String == "ok" {
                done += 1
                sent.insert(item.id)
            } else {
                failed += 1
            }
        }
        try await link.send(["type": "idle"])
        if askDelete && !sent.isEmpty {
            cleanupScope = sent
            wantCleanup = true
        }
        fresh.removeAll { sent.contains($0.id) }
        onPixel += sent.count
        apply()
        current = ""
        phase = .ready
        lastSync = Date()
        UserDefaults.standard.set(lastSync, forKey: "lastSync")
        if stopRequested { message = "Stopped. \(done) sent, the rest stays for next time." }
        else if failed > 0 { message = "\(done) sent, \(failed) failed" }
        else { message = done == 0 ? "Nothing matched your filter" : "\(done) sent to your Pixel" }
    }

    /// Offers only what the Pixel confirms it still has, every part of it.
    private func offerCleanup(_ link: Link) async throws {
        let unsent = Set(fresh.map(\.id))
        let candidates = library.filter { !unsent.contains($0.id) }.map(\.id)
        var present = Set<String>()
        for start in stride(from: 0, to: candidates.count, by: 500) {
            let batch = Array(candidates[start..<min(start + 500, candidates.count)])
            try await link.send(["type": "verify", "ids": batch])
            present.formUnion(try await link.message()["ids"] as? [String] ?? [])
        }
        var parts: [String: [Item]] = [:]
        for item in library { parts[item.asset.localIdentifier, default: []].append(item) }
        let scope = cleanupScope
        let list = parts.values.compactMap { items -> Removable? in
            guard items.allSatisfy({ present.contains($0.id) }) else { return nil }
            if let scope, !items.contains(where: { scope.contains($0.id) }) { return nil }
            let bytes = PHAssetResource.assetResources(for: items[0].asset)
                .reduce(Int64(0)) { $0 + (($1.value(forKey: "fileSize") as? NSNumber)?.int64Value ?? 0) }
            return Removable(asset: items[0].asset, bytes: bytes)
        }.sorted { $0.bytes > $1.bytes }
        if list.isEmpty { message = "Nothing is safe to delete yet" }
        else { cleanup = list }
    }

    private func pull(_ link: Link) async throws {
        try await link.send(["type": "pull"])
        var saved = 0
        while true {
            let header = try await link.message()
            guard header["type"] as? String == "file" else { break }
            let name = header["name"] as? String ?? "file"
            let video = header["kind"] as? String == "video"
            let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
                .appendingPathExtension((name as NSString).pathExtension)
            _ = FileManager.default.createFile(atPath: url.path, contents: nil)
            defer { try? FileManager.default.removeItem(at: url) }
            let handle = try FileHandle(forWritingTo: url)
            current = "Saving \(name)"
            while true {
                let frame = try await link.read()
                if frame.type != 1 { break }
                try handle.write(contentsOf: frame.body)
            }
            try handle.close()
            do {
                if let id = try await Library.save(url, video: video) {
                    // Remember it so it doesn't get sent straight back.
                    var list = UserDefaults.standard.stringArray(forKey: "fromPixel") ?? []
                    list.append(id)
                    UserDefaults.standard.set(list, forKey: "fromPixel")
                }
                try await link.send(["type": "ok"])
                saved += 1
            } catch {
                receiveFailed = true
                try await link.send(["type": "fail"])
            }
        }
        current = ""
        waitingOnPixel = 0
        message = receiveFailed ? "Some files couldn't be saved" : "\(saved) saved from your Pixel"
    }
}
