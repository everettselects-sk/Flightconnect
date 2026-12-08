import XCTest

final class TravelConnectUITests: XCTestCase {
    func testSingleWifiBoxBecomesSigninAndNoTinyLinkIsRequired() {
        let app = XCUIApplication()
        app.launchArguments = ["--ui-testing"]
        app.launch()
        XCTAssertTrue(app.buttons["wifi-box"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["airplane-box"].exists)
        app.buttons["wifi-box"].tap()
        app.buttons["AlaskaWiFi.com"].tap()
        XCTAssertTrue(app.buttons["wifi-box"].label.contains("Open Alaska sign-in"))
        app.buttons["wifi-box"].tap()
        XCTAssertTrue(app.staticTexts["Test sign-in opened"].exists)
    }
    func testAirplaneBoxGivesSupportedControlCenterInstructions() {
        let app = XCUIApplication()
        app.launchArguments = ["--ui-testing"]
        app.launch()
        app.buttons["airplane-box"].tap()
        XCTAssertTrue(app.alerts["Airplane Mode"].waitForExistence(timeout: 3))
        XCTAssertTrue(app.alerts.staticTexts.element(boundBy: 1).label.contains("Control Center"))
    }
}
