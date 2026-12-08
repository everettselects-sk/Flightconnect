import SwiftUI

@main struct TravelConnectApp: App {
    var body: some Scene {
        WindowGroup {
            #if DEBUG
            ContentView(testMode: ProcessInfo.processInfo.arguments.contains("--ui-testing"))
            #else
            ContentView()
            #endif
        }
    }
}
