import AVFoundation
import ImageIO
import Photos

/// One file in the iPhone library (a Live Photo gives two: the picture and its clip).
struct Item: @unchecked Sendable {
    let id: String
    let asset: PHAsset
    let resource: PHAssetResource
    let album: String?
    let isVideo: Bool
    var motion: PHAssetResource? = nil // the moving part of a Live Photo
}

/// What actually gets sent for one item.
struct Outgoing {
    let files: [URL] // a still, then its clip for Live Photos
    let name: String
    var motionMime: String? = nil
}

enum Library {
    /// Everything in the library, newest first.
    static func scan(skip: Set<String>) -> [Item] {
        var albumOf: [String: String] = [:]
        let albums = PHAssetCollection.fetchAssetCollections(with: .album, subtype: .albumRegular, options: nil)
        albums.enumerateObjects { album, _, _ in
            guard let title = album.localizedTitle else { return }
            PHAsset.fetchAssets(in: album, options: nil).enumerateObjects { asset, _, _ in
                if albumOf[asset.localIdentifier] == nil { albumOf[asset.localIdentifier] = title }
            }
        }
        let options = PHFetchOptions()
        options.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
        var items: [Item] = []
        PHAsset.fetchAssets(with: options).enumerateObjects { asset, _, _ in
            if skip.contains(asset.localIdentifier) { return }
            let all = PHAssetResource.assetResources(for: asset)
            // Prefer the edited version, which is what the Photos app shows.
            func pick(_ types: [PHAssetResourceType]) -> PHAssetResource? {
                for t in types { if let r = all.first(where: { $0.type == t }) { return r } }
                return nil
            }
            func add(_ r: PHAssetResource, video: Bool, motion: PHAssetResource? = nil) {
                let id = "\(asset.localIdentifier)|\(r.type.rawValue)" + (motion == nil ? "" : "|motion")
                items.append(Item(id: id, asset: asset, resource: r, album: albumOf[asset.localIdentifier],
                                  isVideo: video, motion: motion))
            }
            if asset.mediaType == .image {
                let clip = asset.mediaSubtypes.contains(.photoLive) ? pick([.fullSizePairedVideo, .pairedVideo]) : nil
                if let r = pick([.fullSizePhoto, .photo]) { add(r, video: false, motion: clip) }
            } else if asset.mediaType == .video {
                if let r = pick([.fullSizeVideo, .video]) { add(r, video: true) }
            }
        }
        return items
    }

    static let screenshots = "Screenshots", recordings = "Screen recordings"
    static let camera = "Camera", downloads = "Downloads", mixed = "Camera & downloads"

    /// The folder group shown in the filter screen. Camera and downloads are told apart later.
    static func group(_ item: Item) -> String {
        if item.asset.mediaSubtypes.contains(.photoScreenshot) { return screenshots }
        if item.isVideo && isRecording(item.resource.originalFilename) { return recordings }
        return item.album ?? mixed
    }

    static func isRecording(_ name: String) -> Bool {
        let upper = name.uppercased()
        return upper.hasPrefix("RPREPLAY") || upper.hasPrefix("SCREENRECORDING") || upper.hasPrefix("SCREEN RECORDING")
    }

    static func fileName(_ item: Item) -> String {
        let all = PHAssetResource.assetResources(for: item.asset)
        let original = all.first { $0.type == .photo || $0.type == .video }?.originalFilename
            ?? item.resource.originalFilename
        let stem = (original as NSString).deletingPathExtension
        let ext = (item.resource.originalFilename as NSString).pathExtension
        return ext.isEmpty ? original : "\(stem).\(ext)"
    }

    static func export(_ item: Item) async throws -> Outgoing {
        let name = fileName(item)
        let still = try await write(item.resource)
        guard let motion = item.motion else { return Outgoing(files: [still], name: name) }
        // A Live Photo becomes one Motion Photo: a JPEG with the clip behind it.
        var made = [still]
        do {
            let clip = try await write(motion)
            made.append(clip)
            let jpeg = try jpegCopy(of: still)
            if jpeg != still { made.append(jpeg) }
            let mp4 = temporary("mp4")
            var video = clip
            var mime = "video/quicktime"
            if let session = AVAssetExportSession(asset: AVURLAsset(url: clip), presetName: AVAssetExportPresetHEVCHighestQuality) {
                session.outputURL = mp4
                session.outputFileType = .mp4
                await session.export()
                if session.status == .completed { video = mp4; mime = "video/mp4"; made.append(mp4) }
            }
            for url in made where url != jpeg && url != video { try? FileManager.default.removeItem(at: url) }
            let stem = (name as NSString).deletingPathExtension
            return Outgoing(files: [jpeg, video], name: stem + "_MP.jpg", motionMime: mime)
        } catch {
            for url in made { try? FileManager.default.removeItem(at: url) }
            throw error
        }
    }

    private static func temporary(_ ext: String) -> URL {
        FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString).appendingPathExtension(ext)
    }

    private static func write(_ resource: PHAssetResource) async throws -> URL {
        let url = temporary((resource.originalFilename as NSString).pathExtension)
        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = true // downloads from iCloud if needed
        try await PHAssetResourceManager.default().writeData(for: resource, toFile: url, options: options)
        return url
    }

    /// Same pixels size, date and camera details, as a top quality JPEG.
    private static func jpegCopy(of url: URL) throws -> URL {
        if ["jpg", "jpeg"].contains(url.pathExtension.lowercased()) { return url }
        let out = temporary("jpg")
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let target = CGImageDestinationCreateWithURL(out as CFURL, "public.jpeg" as CFString, 1, nil)
        else { throw SyncError("Couldn't convert a Live Photo") }
        let options = [kCGImageDestinationLossyCompressionQuality: 0.95] as CFDictionary
        CGImageDestinationAddImageFromSource(target, source, 0, options)
        guard CGImageDestinationFinalize(target) else { throw SyncError("Couldn't convert a Live Photo") }
        return out
    }

    /// Picks the Android folder. iOS has no folders, so this is worked out from what it does record.
    static func folder(for item: Item, name: String, file: URL) async -> String {
        if item.asset.mediaSubtypes.contains(.photoScreenshot) { return "Pictures/Screenshots" }
        if item.isVideo && isRecording(name) {
            return "Movies/ScreenRecordings"
        }
        if let album = item.album { return "Pictures/" + album.replacingOccurrences(of: "/", with: "-") }
        // A file that names a camera maker was shot on a camera; the rest were saved from somewhere.
        let camera: Bool
        if item.isVideo { camera = await videoHasMaker(file) }
        else { camera = imageHasMaker(file) }
        return camera ? "DCIM/Camera" : "Pictures/Downloads"
    }

    private static func imageHasMaker(_ url: URL) -> Bool {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let tiff = props[kCGImagePropertyTIFFDictionary] as? [CFString: Any]
        else { return false }
        return tiff[kCGImagePropertyTIFFMake] != nil
    }

    private static func videoHasMaker(_ url: URL) async -> Bool {
        let asset = AVURLAsset(url: url)
        guard let metadata = try? await asset.load(.metadata) else { return false }
        return metadata.contains {
            $0.identifier == .quickTimeMetadataMake || $0.identifier == .commonIdentifierMake
        }
    }

    /// Saves a file that came from the Pixel and returns its library id.
    static func save(_ url: URL, video: Bool) async throws -> String? {
        let id = Box<String?>(nil)
        try await PHPhotoLibrary.shared().performChanges {
            let request = PHAssetCreationRequest.forAsset()
            request.addResource(with: video ? .video : .photo, fileURL: url, options: nil)
            id.value = request.placeholderForCreatedAsset?.localIdentifier
        }
        return id.value
    }
}
