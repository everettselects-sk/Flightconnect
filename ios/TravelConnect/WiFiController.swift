import SwiftUI
import Network
import NetworkExtension
import CoreLocation

final class NoRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

@MainActor final class WiFiController: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published var connected = false
    @Published var ssid: String?
    @Published var connecting = false
    @Published var message = "Open the Wi-Fi box to choose your flight or hotel network."
    @Published var showSetup = false
    @Published var hotelURL: URL?
    @Published var internetChecked = false
    @Published var automatic: Bool {
        didSet { UserDefaults.standard.set(automatic, forKey: "automatic") }
    }
    var selectedSSID: String { UserDefaults.standard.string(forKey: "selectedSSID") ?? "" }
    private let location = CLLocationManager()
    private let monitor = NWPathMonitor(requiredInterfaceType: .wifi)
    private var active = false
    private var generation = 0
    private var handledSSID: String?
    private var lastAttempt: Date?
    private var suppressed = false
    private var probing = false
    private let testMode: Bool

    init(testMode: Bool = false) {
        self.testMode = testMode
        automatic = UserDefaults.standard.object(forKey: "automatic") as? Bool ?? true
        super.init()
        if testMode { automatic = false; return }
        location.delegate = self
        monitor.pathUpdateHandler = { [weak self] path in
            let available = path.status == .satisfied && path.usesInterfaceType(.wifi)
            Task { @MainActor in
                guard let self else { return }
                if self.connected != available {
                    self.generation += 1
                    self.internetChecked = false
                    if !available { self.ssid = nil; self.handledSSID = nil; self.hotelURL = nil }
                }
                self.connected = available
                self.refresh()
            }
        }
        monitor.start(queue: DispatchQueue(label: "TravelConnect.wifi"))
    }
    var title: String { TravelPolicy.boxTitle(connected: connected, ssid: ssid ?? (selectedSSID.isEmpty ? nil : selectedSSID)) }
    var subtitle: String {
        if connected { return internetChecked ? "Connected · Open sign-in" : "Ready · Tap to sign in" }
        return connecting ? "Connecting… Tap for options" : "Flight or hotel Wi-Fi"
    }
    func foreground(_ value: Bool) {
        active = value
        guard value && !testMode else { return }
        if location.authorizationStatus == .notDetermined { location.requestWhenInUseAuthorization() }
        refresh()
    }
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) { refresh() }
    func refresh() {
        guard !testMode else { return }
        NEHotspotNetwork.fetchCurrent { [weak self] network in
            let name = network?.ssid
            Task { @MainActor in
                guard let self else { return }
                if self.ssid != name { self.generation += 1; self.internetChecked = false }
                self.ssid = name
                if name != nil { self.connected = true; self.connecting = false }
                self.continueAutomatically()
            }
        }
    }
    private func continueAutomatically() {
        guard active, automatic, !suppressed else { return }
        if connected, let name = ssid, let airline = TravelPolicy.airline(name), handledSSID != name {
            handledSSID = name
            open(airline.url)
        } else if !connected, !connecting, !selectedSSID.isEmpty,
                  !UserDefaults.standard.bool(forKey: "selectedProtected"),
                  lastAttempt == nil || Date().timeIntervalSince(lastAttempt!) > 60 {
            join(selectedSSID, password: "", automaticAttempt: true)
        }
        // iOS does not expose nearby scanning. Never cycle through guessed nearby networks.
    }
    func primaryAction() {
        if connected {
            if let airline = TravelPolicy.airline(ssid ?? selectedSSID) { open(airline.url) }
            else { discoverHotel() }
        } else { showSetup = true }
    }
    func join(_ name: String, password: String, automaticAttempt: Bool = false) {
        guard TravelPolicy.validSSID(name) else { message = "Enter the exact Wi-Fi name (1–32 UTF-8 bytes)."; return }
        guard password.isEmpty || (8...63).contains(password.utf8.count) else {
            message = "Check the guest Wi-Fi password from the hotel."; return
        }
        showSetup = false
        if !automaticAttempt { suppressed = false }
        connecting = true
        lastAttempt = Date()
        message = "Approve iPhone’s request to join \(name)."
        UserDefaults.standard.set(name, forKey: "selectedSSID")
        UserDefaults.standard.set(!password.isEmpty, forKey: "selectedProtected")
        if testMode { connected = true; ssid = name; connecting = false; message = "Test Wi-Fi ready"; return }
        let configuration = password.isEmpty ? NEHotspotConfiguration(ssid: name)
            : NEHotspotConfiguration(ssid: name, passphrase: password, isWEP: false)
        configuration.joinOnce = false // Keep the platform-owned profile; never remove it to retry.
        NEHotspotConfigurationManager.shared.apply(configuration) { [weak self] error in
            Task { @MainActor in
                guard let self else { return }
                self.connecting = false
                let nsError = error as NSError?
                let already = nsError?.domain == NEHotspotConfigurationErrorDomain && nsError?.code == NEHotspotConfigurationError.alreadyAssociated.rawValue
                if let nsError, !already {
                    if nsError.code == NEHotspotConfigurationError.userDenied.rawValue { self.suppressed = true }
                    self.message = "iPhone did not join this network. Check the exact name/password and Wi-Fi in Control Center. (\(nsError.code))"
                } else {
                    self.message = "Network configuration accepted. Waiting for a confirmed Wi-Fi connection."
                    self.refresh()
                }
            }
        }
    }
    func open(_ url: URL) {
        guard !testMode else { message = "Test sign-in opened"; return }
        UIApplication.shared.open(url) { [weak self] opened in
            Task { @MainActor in self?.message = opened ? "Opened sign-in in your browser." : "The sign-in page could not open." }
        }
    }
    func discoverHotel() {
        guard connected, !probing else { return }
        if testMode { message = "Test hotel sign-in"; return }
        probing = true
        message = "Looking for this Wi-Fi network’s sign-in page…"
        let revision = generation
        Task {
            let configuration = URLSessionConfiguration.ephemeral
            configuration.allowsCellularAccess = false
            configuration.timeoutIntervalForRequest = 8
            configuration.timeoutIntervalForResource = 10
            let delegate = NoRedirect()
            let session = URLSession(configuration: configuration, delegate: delegate, delegateQueue: nil)
            defer { session.invalidateAndCancel(); probing = false }
            let probe = URL(string: "http://connectivitycheck.gstatic.com/generate_204")!
            do {
                let (_, response) = try await session.data(from: probe)
                guard connected, generation == revision, let http = response as? HTTPURLResponse else { return }
                if http.statusCode == 204 { internetChecked = true; message = "The Wi-Fi internet check passed." }
                else if http.statusCode == 200 { hotelURL = probe }
                else if (300...399).contains(http.statusCode), let page = TravelPolicy.portalURL(location: http.value(forHTTPHeaderField: "Location"), base: probe) { hotelURL = page }
                else { message = "No sign-in page responded. Use the iPhone’s Wi-Fi sign-in prompt, then try again." }
            } catch { if connected && generation == revision { message = "Sign-in did not respond over Wi-Fi. Finish the iPhone’s network sign-in or retry the box." } }
        }
    }
}
