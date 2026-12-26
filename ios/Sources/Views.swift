import SwiftUI

enum Theme {
    static let accent = Color(red: 0.36, green: 0.36, blue: 0.95)
    static let gradient = LinearGradient(colors: [Color(red: 0.23, green: 0.38, blue: 0.94),
                                                  Color(red: 0.55, green: 0.30, blue: 0.92)],
                                         startPoint: .topLeading, endPoint: .bottomTrailing)
}

struct Card<Content: View>: View {
    @ViewBuilder var content: Content
    var body: some View {
        VStack(alignment: .leading, spacing: 12) { content }
            .padding(18)
            .frame(maxWidth: .infinity, alignment: .leading)
            .modifier(Frosted(radius: 26))
    }
}

/// Liquid Glass on iOS 26, frosted material before that. The slider adds solidity.
struct Frosted: ViewModifier {
    var radius: CGFloat
    @AppStorage("solidity") var solidity = 0.15

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        let tinted = content.background(Color(.secondarySystemGroupedBackground).opacity(solidity), in: shape)
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            tinted.glassEffect(.regular, in: shape)
        } else {
            tinted.background(.ultraThinMaterial, in: shape)
        }
        #else
        tinted.background(.ultraThinMaterial, in: shape)
        #endif
    }
}

/// Soft colour behind the glass, so there is something to see through it.
struct Backdrop: View {
    var body: some View {
        ZStack {
            Color(.systemGroupedBackground)
            Circle().fill(Color.blue.opacity(0.45)).frame(width: 320).blur(radius: 70).offset(x: -130, y: -250)
            Circle().fill(Color.purple.opacity(0.40)).frame(width: 300).blur(radius: 70).offset(x: 140, y: -20)
            Circle().fill(Color.teal.opacity(0.35)).frame(width: 300).blur(radius: 70).offset(x: -90, y: 300)
        }
        .ignoresSafeArea()
    }
}

struct AppearanceView: View {
    @AppStorage("solidity") private var solidity = 0.15

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    Card {
                        Text("Glass").font(.headline)
                        HStack {
                            Text("Clear").font(.footnote)
                            Slider(value: $solidity, in: 0...1)
                            Text("Solid").font(.footnote)
                        }
                    }
                    Card {
                        Text("Preview").font(.headline)
                        Text("Every card in the app follows this slider.").foregroundStyle(.secondary)
                    }
                }
                .padding(18)
            }
            .background(Backdrop())
            .navigationTitle("Appearance")
        }
    }
}

struct BigButton: View {
    let title: String
    let icon: String
    let action: () -> Void
    @Environment(\.isEnabled) var enabled

    var body: some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .font(.headline)
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 17)
                .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                .opacity(enabled ? 1 : 0.4)
        }
    }
}

struct RootView: View {
    @EnvironmentObject var model: SyncModel

    var body: some View {
        TabView {
            ContentView().tabItem { Label("Sync", systemImage: "arrow.triangle.2.circlepath") }
            AppearanceView().tabItem { Label("Appearance", systemImage: "paintpalette") }
        }
        .sheet(isPresented: Binding(get: { model.cleanup != nil }, set: { if !$0 { model.cleanup = nil } })) {
            CleanupView(items: model.cleanup ?? []).environmentObject(model)
        }
    }
}

struct ContentView: View {
    @EnvironmentObject var model: SyncModel
    @State private var entry = ""
    @State private var showFilter = false
    @State private var showSettings = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    if model.paired { home } else { setup }
                }
                .padding(18)
            }
            .background(Backdrop())
            .navigationTitle("PixSync")
            .toolbar {
                if model.paired {
                    Button { showSettings = true } label: { Image(systemName: "gearshape") }
                }
            }
            .sheet(isPresented: $showFilter) { FilterView().environmentObject(model) }
            .sheet(isPresented: $showSettings) { SettingsView().environmentObject(model) }
        }
    }

    private var setup: some View {
        VStack(spacing: 18) {
            Image(systemName: "iphone.and.arrow.forward")
                .font(.system(size: 60)).foregroundStyle(.white)
                .frame(maxWidth: .infinity).padding(.vertical, 50)
                .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 32, style: .continuous))
            Text("Enter the pairing code shown on your Pixel").multilineTextAlignment(.center)
            TextField("XXXXX-XXXXX", text: $entry)
                .font(.title2.monospaced())
                .multilineTextAlignment(.center)
                .textInputAutocapitalization(.characters)
                .autocorrectionDisabled()
                .padding()
                .modifier(Frosted(radius: 20))
            BigButton(title: "Pair", icon: "link") { model.pair(entry) }
                .disabled(entry.filter { $0.isLetter || $0.isNumber }.count != 10)
        }
    }

    @ViewBuilder private var home: some View {
        hero
        HStack(spacing: 12) {
            tile("\(model.selected.count)", "to send", "arrow.up.circle.fill")
            tile("\(model.onPixel)", "on Pixel", "checkmark.circle.fill")
        }
        Button { showFilter = true } label: {
            Card {
                HStack {
                    Label("What to send", systemImage: "slider.horizontal.3").font(.headline)
                    Spacer()
                    Image(systemName: "chevron.right").foregroundStyle(.secondary)
                }
                Text(summary).font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .buttonStyle(.plain)
        .disabled(model.phase == .sending)

        if model.waitingOnPixel > 0 {
            Card {
                Label("\(model.waitingOnPixel) waiting on your Pixel", systemImage: "arrow.down.circle.fill").font(.headline)
                Button("Save to this iPhone") { model.receiveNow() }.buttonStyle(.borderedProminent)
            }
        }

        switch model.phase {
        case .sending:
            BigButton(title: "Stop after this file", icon: "pause.fill") { model.stopSending() }
        case .failed:
            BigButton(title: "Try again", icon: "arrow.clockwise") { model.start() }
        default:
            BigButton(title: model.selected.isEmpty ? "Nothing new to send" : "Send \(model.selected.count) items",
                      icon: "arrow.up") { model.send() }
                .disabled(model.phase != .ready || model.selected.isEmpty)
        }
        Button { model.freeUpSpace() } label: {
            Label("Free up space", systemImage: "trash").frame(maxWidth: .infinity)
        }
        .buttonStyle(.bordered)
        .controlSize(.large)
        .disabled(model.phase != .ready || model.onPixel == 0)
        if let date = model.lastSync {
            Text("Last sync \(date.formatted(.relative(presentation: .named)))")
                .font(.footnote).foregroundStyle(.secondary)
        }
    }

    private var hero: some View {
        VStack(spacing: 14) {
            Ring(phase: model.phase, done: model.done, total: model.total).frame(width: 170, height: 170)
            Text(model.message).font(.headline).multilineTextAlignment(.center)
            Text(model.current.isEmpty ? " " : model.current).font(.caption).opacity(0.8).lineLimit(1)
        }
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity)
        .padding(24)
        .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 32, style: .continuous))
        .shadow(color: Theme.accent.opacity(0.3), radius: 18, y: 8)
    }

    private func tile(_ value: String, _ label: String, _ icon: String) -> some View {
        Card {
            Image(systemName: icon).font(.title2).foregroundStyle(Theme.accent)
            Text(value).font(.title.bold()).monospacedDigit()
            Text(label).font(.footnote).foregroundStyle(.secondary)
        }
    }

    private var summary: String {
        let f = model.filter
        if f.isDefault { return "Everything new" }
        var parts: [String] = []
        parts.append(f.photos && f.videos ? "Photos and videos" : f.photos ? "Photos" : f.videos ? "Videos" : "No type chosen")
        parts.append(f.when.rawValue)
        if !f.excluded.isEmpty { parts.append("\(f.excluded.count) folders off") }
        return parts.joined(separator: " · ")
    }
}

struct Ring: View {
    let phase: SyncModel.Phase
    let done: Int
    let total: Int
    @State private var spin = false

    var body: some View {
        ZStack {
            Circle().stroke(.white.opacity(0.22), lineWidth: 12)
            switch phase {
            case .setup, .searching, .checking:
                Circle().trim(from: 0, to: 0.22)
                    .stroke(.white, style: StrokeStyle(lineWidth: 12, lineCap: .round))
                    .rotationEffect(.degrees(spin ? 360 : 0))
                    .onAppear {
                        spin = false
                        withAnimation(.linear(duration: 1.4).repeatForever(autoreverses: false)) { spin = true }
                    }
                Image(systemName: "wifi").font(.system(size: 40))
            case .sending:
                Circle().trim(from: 0, to: total == 0 ? 0 : CGFloat(done) / CGFloat(total))
                    .stroke(.white, style: StrokeStyle(lineWidth: 12, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                    .animation(.spring(), value: done)
                VStack {
                    Text("\(done)").font(.system(size: 44, weight: .light, design: .rounded)).monospacedDigit()
                    Text("of \(total)").opacity(0.8)
                }
            case .ready:
                Circle().stroke(.white, lineWidth: 12)
                Image(systemName: "checkmark").font(.system(size: 52, weight: .light))
            case .failed:
                Image(systemName: "exclamationmark.triangle").font(.system(size: 46))
            }
        }
    }
}

struct FilterView: View {
    @EnvironmentObject var model: SyncModel
    @Environment(\.dismiss) private var dismiss

    private var names: [FolderCount] {
        model.folders.flatMap { folder -> [FolderCount] in
            folder.name == Library.mixed
                ? [FolderCount(name: Library.camera, count: nil), FolderCount(name: Library.downloads, count: nil)]
                : [folder]
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Type") {
                    Toggle("Photos", isOn: $model.filter.photos)
                    Toggle("Videos", isOn: $model.filter.videos)
                }
                Section("Date") {
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: 4), spacing: 8) {
                        ForEach(Filter.When.allCases) { when in
                            Button { model.filter.when = when } label: {
                                Text(when.rawValue).font(.footnote.bold()).lineLimit(1).minimumScaleFactor(0.7)
                                    .frame(maxWidth: .infinity).padding(.vertical, 9)
                                    .foregroundStyle(model.filter.when == when ? Color.white : Color.primary)
                                    .background(model.filter.when == when ? Theme.accent : Color(.systemFill), in: Capsule())
                            }
                            .buttonStyle(.borderless)
                        }
                    }
                    if model.filter.when == .custom {
                        DatePicker("From", selection: $model.filter.from, displayedComponents: .date)
                        DatePicker("To", selection: $model.filter.to, displayedComponents: .date)
                    }
                }
                Section("Folders") {
                    if names.isEmpty { Text("Connect to your Pixel to list folders").foregroundStyle(.secondary) }
                    ForEach(names) { folder in
                        Toggle(isOn: Binding(
                            get: { !model.filter.excluded.contains(folder.name) },
                            set: { on in
                                if on { model.filter.excluded.remove(folder.name) }
                                else { model.filter.excluded.insert(folder.name) }
                            })) {
                            HStack {
                                Text(folder.name)
                                Spacer()
                                if let count = folder.count { Text("\(count)").foregroundStyle(.secondary) }
                            }
                        }
                    }
                }
                Section { Button("Reset filter") { model.filter = Filter() } }
            }
            .navigationTitle("\(model.selected.count) to send")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Done") { dismiss() } }
        }
    }
}

struct SettingsView: View {
    @EnvironmentObject var model: SyncModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle("Send new items when connected", isOn: $model.autoSend)
                    Toggle("Save files from Pixel when connected", isOn: $model.autoReceive)
                } header: { Text("When to sync") } footer: {
                    Text("Turn these off to press the button yourself each time.")
                }
                Section {
                    Toggle("Ask to delete after sending", isOn: $model.askDelete)
                } header: { Text("Storage") }
                Section {
                    Button("Check library again") { model.rescan(); dismiss() }.disabled(model.phase != .ready)
                }
                Section { Button("Enter a different code", role: .destructive) { model.unpair(); dismiss() } }
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Done") { dismiss() } }
        }
    }
}
