import Photos
import SwiftUI

struct Removable: Identifiable {
    let asset: PHAsset
    let bytes: Int64
    var id: String { asset.localIdentifier }
}

/// Age groups used to sort what can be deleted.
enum Age: Int, CaseIterable {
    case day, week, month, quarter, half, year, older

    var title: String {
        ["Last 24 hours", "Last week", "Last month", "Last 3 months", "Last 6 months", "Last year", "Older"][rawValue]
    }

    init(_ date: Date?) {
        let presets: [Filter.When] = [.day, .week, .month, .quarter, .half, .year]
        guard let date, let i = presets.firstIndex(where: { date >= ($0.start ?? .distantPast) }) else {
            self = .older
            return
        }
        self = Age(rawValue: i) ?? .older
    }
}

/// Choose all, some or none of the sent items to remove from the iPhone.
struct CleanupView: View {
    let items: [Removable]
    @EnvironmentObject var model: SyncModel
    @Environment(\.dismiss) var dismiss
    @State var picked: Set<String> = []

    private var chosen: [Removable] { items.filter { picked.contains($0.id) } }

    private func group(_ age: Age) -> [Removable] {
        items.filter { Age($0.asset.creationDate) == age }
            .sorted { ($0.asset.creationDate ?? .distantPast) > ($1.asset.creationDate ?? .distantPast) }
    }

    private func size(_ list: [Removable]) -> String {
        ByteCountFormatter.string(fromByteCount: list.reduce(0) { $0 + $1.bytes }, countStyle: .file)
    }

    @ViewBuilder private func section(_ age: Age) -> some View {
        let list = group(age)
        if !list.isEmpty {
            Section {
                ForEach(list) { item in cell(item) }
            } header: {
                header(age, list)
            }
        }
    }

    private func header(_ age: Age, _ list: [Removable]) -> some View {
        let all = list.allSatisfy { picked.contains($0.id) }
        return HStack {
            Text(age.title).font(.headline)
            Spacer()
            Button(all ? "Clear" : "Select") {
                if all { picked.subtract(list.map(\.id)) }
                else { picked.formUnion(list.map(\.id)) }
            }
            .font(.subheadline)
        }
        .padding(.top, 8)
    }

    private func cell(_ item: Removable) -> some View {
        let on = picked.contains(item.id)
        let caption: String = (item.asset.mediaType == .video ? "▶ " : "") + size([item])
        return Button {
            if on { picked.remove(item.id) }
            else { picked.insert(item.id) }
        } label: {
            Thumbnail(asset: item.asset)
                .overlay(alignment: .topTrailing) {
                    Image(systemName: on ? "checkmark.circle.fill" : "circle")
                        .font(.title3).foregroundStyle(.white).shadow(radius: 2).padding(6)
                }
                .overlay(alignment: .bottomLeading) {
                    Text(caption).font(.caption2.bold()).foregroundStyle(.white).shadow(radius: 2).padding(6)
                }
                .opacity(on ? 0.7 : 1)
        }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Text("These are on your Pixel. That doesn't mean Google Photos has backed them up yet, so check that first. Deleting an edited photo also removes its unedited original.")
                        .font(.footnote).foregroundStyle(.secondary)
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: 3), spacing: 4) {
                        ForEach(Age.allCases, id: \.self) { age in section(age) }
                    }
                }
                .padding(14)
            }
            .safeAreaInset(edge: .bottom) {
                VStack(spacing: 8) {
                    BigButton(title: picked.isEmpty ? "Choose what to delete" : "Delete \(picked.count) · \(size(chosen))",
                              icon: "trash") {
                        Task { await model.delete(chosen) }
                    }
                    .disabled(picked.isEmpty)
                    Text("Space is freed once you empty Recently Deleted in Photos.")
                        .font(.caption).foregroundStyle(.secondary)
                }
                .padding(14)
                .modifier(Frosted(radius: 24))
            }
            .navigationTitle("Free up space")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Keep all") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(picked.count == items.count ? "Select none" : "Select all") {
                        picked = picked.count == items.count ? [] : Set(items.map(\.id))
                    }
                }
            }
        }
    }
}

struct Thumbnail: View {
    let asset: PHAsset
    @State private var image: UIImage?

    var body: some View {
        Color(.systemFill)
            .aspectRatio(1, contentMode: .fit)
            .overlay { if let image { Image(uiImage: image).resizable().scaledToFill() } }
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .onAppear {
                let options = PHImageRequestOptions()
                options.isNetworkAccessAllowed = true
                PHImageManager.default().requestImage(for: asset, targetSize: CGSize(width: 300, height: 300),
                                                      contentMode: .aspectFill, options: options) { result, _ in
                    if let result { image = result }
                }
            }
    }
}
