import XCTest
@testable import VaaniqCore

final class VaaniqActionTests: XCTestCase {
    func testDecodesSendEmail() {
        let action = VaaniqAction.decode(
            fromJSON: #"{"action":"send_email","to":"a@b.com","subject":"Hi","body":"Yo","reply":"Draft ready"}"#)
        XCTAssertEqual(action, .sendEmail(to: "a@b.com", subject: "Hi", body: "Yo", reply: "Draft ready"))
    }

    func testUnknownActionFallsBackToChat() {
        let action = VaaniqAction.decode(fromJSON: #"{"action":"delete_everything","reply":"No"}"#)
        XCTAssertEqual(action, .chat(reply: "No"))
    }

    func testMalformedJSONFallsBackToChat() {
        let action = VaaniqAction.decode(fromJSON: "not json")
        if case .chat = action {} else { XCTFail("expected chat fallback") }
    }

    func testRustCoreKeywordReminder() {
        // Exercises the real Rust FFI end-to-end (requires libvaaniq_core.a).
        let action = VaaniqCore.parse("remind me to call Aman tomorrow at 5 pm")
        if case .createReminder(let title, _, _) = action {
            XCTAssertTrue(title.lowercased().contains("call aman"))
        } else {
            XCTFail("expected reminder, got \(action)")
        }
    }

    func testRustCoreRejectsDangerousURL() {
        let action = VaaniqCore.parse(#"{"action":"open_url","url":"file:///etc/passwd","reply":"x"}"#)
        if case .openURL = action { XCTFail("dangerous URL must not pass validation") }
    }
}
