import XCTest
@testable import VaaniqCore

// Note: Rust FFI behaviour is covered by `cargo test` in
// Rust/vaaniq-core; Swift tests here avoid linking libvaaniq_core.a.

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



    func testDecodesCustomActionResults() {
        XCTAssertEqual(
            VaaniqAction.decode(fromJSON: #"{"action":"none","reply":""}"#), .none)
        XCTAssertEqual(
            VaaniqAction.decode(fromJSON: #"{"action":"remember","fact":"car is KL 13","reply":"Saved"}"#),
            .remember(fact: "car is KL 13", reply: "Saved"))
        if case .runShortcut(let name, _, _) = VaaniqAction.decode(
            fromJSON: #"{"action":"run_shortcut","name":"Movie Mode","url":"shortcuts://run-shortcut?name=Movie%20Mode","reply":"On"}"#) {
            XCTAssertEqual(name, "Movie Mode")
        } else { XCTFail("expected runShortcut") }
    }

    @MainActor
    func testMemoryStoreRoundTripAndSearch() throws {
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("vaaniq-memory-test-\(UUID().uuidString).sealed")
        defer { try? FileManager.default.removeItem(at: url) }
        let store = MemoryStore(fileURL: url)
        store.remember("my car number is KL 13 AB 1234")
        store.remember("wifi password is hunter2")
        XCTAssertEqual(store.search("car").first?.text.contains("KL 13"), true)
        // Sealed file must not contain plaintext.
        let sealed = try Data(contentsOf: url)
        XCTAssertNil(String(data: sealed, encoding: .utf8)?.range(of: "hunter2"))
        // Reload decrypts.
        let reloaded = MemoryStore(fileURL: url)
        XCTAssertEqual(reloaded.memories.count, 2)
        XCTAssertEqual(reloaded.forget(matching: "wifi"), 1)
        XCTAssertEqual(reloaded.memories.count, 1)
    }

    @MainActor
    func testCustomActionRulesJSON() {
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("vaaniq-actions-test-\(UUID().uuidString).json")
        defer { try? FileManager.default.removeItem(at: url) }
        let store = CustomActionStore(fileURL: url)
        XCTAssertFalse(store.actions.isEmpty)  // starters seeded
        XCTAssertTrue(store.rulesJSON.contains("who are you"))
    }

    @MainActor
    func testForgetWithStopWordsDeletesNothing() {
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("vaaniq-memory-test-\(UUID().uuidString).sealed")
        defer { try? FileManager.default.removeItem(at: url) }
        let store = MemoryStore(fileURL: url)
        store.remember("wifi password is hunter2")
        XCTAssertEqual(store.forget(matching: "that"), 0)
        XCTAssertEqual(store.forget(matching: "the"), 0)
        XCTAssertEqual(store.memories.count, 1)
        XCTAssertTrue(store.search("what is it").isEmpty)
        XCTAssertTrue(store.promptContext(for: "what is it").isEmpty)
    }

    @MainActor
    func testCorruptMemoryFileIsNotOverwritten() throws {
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("vaaniq-memory-test-\(UUID().uuidString).sealed")
        defer { try? FileManager.default.removeItem(at: url) }
        try Data("not sealed data".utf8).write(to: url)
        let store = MemoryStore(fileURL: url)
        XCTAssertNotNil(store.loadError)
        XCTAssertNil(store.remember("should not save over corrupt data"))
    }
}
