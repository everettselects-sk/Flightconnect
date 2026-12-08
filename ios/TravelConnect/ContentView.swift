import SwiftUI
import WebKit

struct ContentView: View {
    @StateObject private var wifi: WiFiController
    @Environment(\.scenePhase) private var phase
    @State private var help = false
    @State private var airplaneHelp = false
    @State private var name = ""
    @State private var password = ""
    init(testMode: Bool = false) { _wifi = StateObject(wrappedValue: WiFiController(testMode: testMode)) }
    private let mint = Color(red: 0.29, green: 0.90, blue: 0.63)
    private let purple = Color(red: 0.68, green: 0.55, blue: 1)
    var body: some View {
        GeometryReader { geometry in
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    Text("Travel Connect").font(.largeTitle).foregroundStyle(mint)
                    Text("Wi-Fi for flights and hotels").font(.title3)
                    VStack(alignment: .leading, spacing: 8) {
                        Text(wifi.ssid ?? (wifi.connected ? "Wi-Fi connected" : "Choose your flight or hotel Wi-Fi")).font(.headline)
                        Text(wifi.connected ? "Ready for sign-in" : wifi.connecting ? "Connecting…" : "Not connected to Wi-Fi")
                            .foregroundStyle(.secondary)
                    }.padding().frame(maxWidth: .infinity, alignment: .leading).background(Color.white.opacity(0.10), in: RoundedRectangle(cornerRadius: 20))
                    HStack(spacing: 12) {
                        tile(title: wifi.title, subtitle: wifi.subtitle, symbol: "wifi", active: wifi.connected, accent: mint,
                             size: (geometry.size.width - 44) / 2, action: wifi.primaryAction)
                            .accessibilityIdentifier("wifi-box")
                        tile(title: "Airplane Mode", subtitle: "Use Control Center", symbol: "airplane", active: false, accent: purple,
                             size: (geometry.size.width - 44) / 2) { airplaneHelp = true }
                            .accessibilityIdentifier("airplane-box")
                    }
                    Text(wifi.message).font(.callout)
                    Button(help ? "Hide help" : "Connection help") { help.toggle() }.foregroundStyle(purple)
                    if help {
                        Toggle("Automatic reconnect", isOn: $wifi.automatic)
                        Text("iPhone requests approval when adding a network. iOS does not let this app scan nearby Wi-Fi or read airplane-mode state.").font(.footnote)
                        Text("For an existing airline session, keep the saved network and browser data. In Wi-Fi network details, a Fixed Private Wi-Fi Address keeps the private address from rotating. This app does not change that setting or your MAC address.").font(.footnote)
                        Button("Choose a different network") { wifi.showSetup = true }
                        Button("Refresh connection") { wifi.refresh() }
                    }
                    Text("TravelConnect \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "") · iOS Build \(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "")")
                        .font(.caption).foregroundStyle(.secondary)
                }.padding(16)
            }.background(Color(red: 0.043, green: 0.063, blue: 0.125))
        }
        .preferredColorScheme(.dark)
        .onAppear { wifi.foreground(true) }
        .onChange(of: phase) { value in wifi.foreground(value == .active) }
        .alert("Airplane Mode", isPresented: $airplaneHelp) {
            Button("Done", role: .cancel) {}
        } message: { Text("Open Control Center, turn on Airplane Mode as directed by the crew, then turn Wi-Fi back on. iOS keeps these controls in the system.") }
        .sheet(isPresented: $wifi.showSetup) {
            NavigationStack {
                Form {
                    Section("Flight Wi-Fi") {
                        ForEach(TravelPolicy.airlineNetworks, id: \.self) { ssid in
                            Button(ssid) { wifi.join(ssid, password: "") }
                        }
                    }
                    Section("Hotel or another network") {
                        TextField("Exact Wi-Fi name", text: $name).textInputAutocapitalization(.never).autocorrectionDisabled()
                        SecureField("Wi-Fi password (leave blank for open Wi-Fi)", text: $password)
                        Button("Connect") { let secret = password; password = ""; wifi.join(name, password: secret) }
                    }
                    Text("Use the network name provided by the crew or front desk. iOS does not provide a nearby network list to apps.").font(.footnote)
                }.navigationTitle("Connect Wi-Fi")
                    .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { password = ""; wifi.showSetup = false } } }
            }.onAppear { name = wifi.selectedSSID }
        }
        .sheet(isPresented: Binding(get: { wifi.hotelURL != nil }, set: { if !$0 { wifi.hotelURL = nil } })) {
            NavigationStack {
                if let url = wifi.hotelURL { HotelPage(url: url).navigationTitle("Wi-Fi sign-in")
                    .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { wifi.hotelURL = nil; wifi.refresh() } } } }
            }
        }
    }
    private func tile(title: String, subtitle: String, symbol: String, active: Bool, accent: Color, size: CGFloat, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 10) {
                Image(systemName: symbol).font(.system(size: 38))
                Text(title).font(.headline).multilineTextAlignment(.center)
                Text(subtitle).font(.caption).multilineTextAlignment(.center)
            }.padding(10).frame(maxWidth: .infinity).frame(minHeight: max(170, size))
                .foregroundStyle(active ? Color.black : accent)
                .background(active ? mint : Color.clear, in: RoundedRectangle(cornerRadius: 20))
                .overlay(RoundedRectangle(cornerRadius: 20).stroke(active ? mint : accent, lineWidth: 2))
        }.buttonStyle(.plain)
    }
}

struct HotelPage: UIViewRepresentable {
    let url: URL
    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .default() // Preserve hotel cookies between app sessions.
        let view = WKWebView(frame: .zero, configuration: configuration)
        view.load(URLRequest(url: url))
        return view
    }
    func updateUIView(_ view: WKWebView, context: Context) {}
}
