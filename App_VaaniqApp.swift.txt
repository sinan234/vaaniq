import SwiftUI

@main
struct VaaniqApp: App {
    @StateObject private var viewModel = VaaniqViewModel()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(viewModel)
                .preferredColorScheme(.dark)
                .onOpenURL { url in
                    // vaaniq://listen  (used by the App Intent / Action Button)
                    if url.host == "listen" || url.path.contains("listen") {
                        viewModel.startListeningFromShortcut()
                    }
                }
        }
    }
}
