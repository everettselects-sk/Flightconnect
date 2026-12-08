import XCTest
@testable import TravelConnect

final class TravelPolicyTests: XCTestCase {
    func testAirlineAliasesAndLookalikes() {
        XCTAssertEqual(TravelPolicy.airline("Free WiFi at AlaskaWiFi.com")?.name, "Alaska")
        XCTAssertEqual(TravelPolicy.airline("ALASKAWIFI.COM")?.url.absoluteString, "https://alaskawifi.com")
        XCTAssertNil(TravelPolicy.airline("AlaskaWiFi.com.evil.test"))
        XCTAssertNil(TravelPolicy.airline("gogoinflight"))
        XCTAssertNil(TravelPolicy.airline(nil))
    }
    func testOneBoxChangesFromJoiningToAirlineOrHotelSignIn() {
        XCTAssertEqual(TravelPolicy.boxTitle(connected: false, ssid: "AlaskaWiFi.com"), "Connect Wi-Fi")
        XCTAssertEqual(TravelPolicy.boxTitle(connected: true, ssid: "AlaskaWiFi.com"), "Open Alaska sign-in")
        XCTAssertEqual(TravelPolicy.boxTitle(connected: true, ssid: "Hotel Guest"), "Open Wi-Fi sign-in")
    }
    func testSSIDUsesByteLimit() {
        XCTAssertFalse(TravelPolicy.validSSID(""))
        XCTAssertTrue(TravelPolicy.validSSID(String(repeating: "a", count: 32)))
        XCTAssertFalse(TravelPolicy.validSSID(String(repeating: "a", count: 33)))
        XCTAssertFalse(TravelPolicy.validSSID(String(repeating: "🏒", count: 9)))
    }
    func testHotelRedirectAcceptsOnlyWebURLsWithoutEmbeddedCredentials() {
        let base = URL(string: "http://connectivitycheck.gstatic.com/generate_204")!
        XCTAssertEqual(TravelPolicy.portalURL(location: "https://guest.example/login", base: base)?.host, "guest.example")
        XCTAssertEqual(TravelPolicy.portalURL(location: "/login", base: base)?.path, "/login")
        for value in ["javascript:alert(1)", "file:///private/data", "https://user:password@hotel.example"] {
            XCTAssertNil(TravelPolicy.portalURL(location: value, base: base))
        }
    }
}
