import SwiftUI

@main
struct PixSyncApp: App {
    @StateObject private var model = SyncModel()
    @Environment(\.scenePhase) private var scene

    var body: some Scene {
        WindowGroup {
            RootView().environmentObject(model).tint(Theme.accent)
        }
        .onChange(of: scene) { phase in
            if phase == .active && !model.connected { model.start() }
            if phase == .background { model.stop() }
        }
    }
}
