import SwiftUI
import ShipOnceMobile

@main
struct ShipOnceApp: App {
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            ZStack {
                MobileRoot().ignoresSafeArea(edges: .all)
                if phase != .active {
                    Color(uiColor: .systemBackground).ignoresSafeArea()
                }
            }
        }
    }
}

struct MobileRoot: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        let configured = Bundle.main.object(forInfoDictionaryKey: "ShipOnceOrigin") as? String
        return MainViewControllerKt.MainViewController(origin: configured ?? "")
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
