import SwiftUI

@main
struct iOSApp: App {
    var body: some Scene {
        WindowGroup {
            ContentView()
            #if DEBUG
                // `simctl launch … -landscape` (or -landscapeLeft) turns the app sideways: the simulator has no rotate command
                .onAppear {
                    let args = ProcessInfo.processInfo.arguments
                    guard #available(iOS 16, *), args.contains("-landscape") || args.contains("-landscapeLeft") else { return }
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) {
                        let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene
                        scene?.requestGeometryUpdate(.iOS(interfaceOrientations: args.contains("-landscapeLeft") ? .landscapeLeft : .landscapeRight))
                    }
                }
            #endif
        }
    }
}
