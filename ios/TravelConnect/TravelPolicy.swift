import Foundation

enum TravelPolicy {
    static let airlineNetworks = ["AlaskaWiFi.com", "Free WiFi at AlaskaWiFi.com", "DeltaWiFi.com", "aainflight.com", "AA-Inflight", "SouthwestWiFi"]
    static func airline(_ ssid: String?) -> (name: String, url: URL)? {
        let pair: (String, String)
        switch ssid?.lowercased() {
        case "alaskawifi.com", "free wifi at alaskawifi.com": pair = ("Alaska", "https://alaskawifi.com")
        case "deltawifi.com": pair = ("Delta", "https://deltawifi.com")
        case "aainflight.com", "aa-inflight": pair = ("American", "https://aainflight.com")
        case "southwestwifi": pair = ("Southwest", "https://southwestwifi.com")
        default: return nil
        }
        return (pair.0, URL(string: pair.1)!)
    }
    static func validSSID(_ value: String) -> Bool { (1...32).contains(value.utf8.count) && !value.contains("\n") }
    static func portalURL(location: String?, base: URL) -> URL? {
        guard let value = location, !value.isEmpty,
              let url = URL(string: value, relativeTo: base)?.absoluteURL,
              ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host != nil,
              url.user == nil, url.password == nil else { return nil }
        return url
    }
    static func boxTitle(connected: Bool, ssid: String?) -> String {
        guard connected else { return "Connect Wi-Fi" }
        if let airline = airline(ssid) { return "Open \(airline.name) sign-in" }
        return "Open Wi-Fi sign-in"
    }
}
