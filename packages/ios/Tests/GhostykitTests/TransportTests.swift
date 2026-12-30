import XCTest
@testable import GhostykitAGUI

/// El transporte contra respuestas de mentira, sin red.
final class TransportTests: XCTestCase {
    final class Stub: URLProtocol {
        nonisolated(unsafe) static var answers: [(Int, [String: String], String)] = []
        nonisolated(unsafe) static var asked: [URLRequest] = []
        override class func canInit(with r: URLRequest) -> Bool { true }
        override class func canonicalRequest(for r: URLRequest) -> URLRequest { r }
        override func stopLoading() {}
        override func startLoading() {
            Self.asked.append(request)
            let (status, head, body) = Self.answers.removeFirst()
            client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: head)!, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data(body.utf8)); client?.urlProtocolDidFinishLoading(self)
        }
    }
    private let sse = "data: {\"type\":\"RUN_STARTED\"}\n\ndata: {\"type\":\"TEXT_MESSAGE_CONTENT\",\"messageId\":\"a\",\"delta\":\"ñandú 🎬\"}\n\ndata: {\"type\":\"RUN_FINISHED\"}\n\n"
    private func transport(_ answers: [(Int, [String: String], String)], renews: Bool = true, retries: Int = 2) -> AGUITransport {
        Stub.answers = answers; Stub.asked = []
        let c = URLSessionConfiguration.ephemeral; c.protocolClasses = [Stub.self]
        return AGUITransport(url: URL(string: "https://example.com/agui")!, session: URLSession(configuration: c), retries: retries, renewsAuth: renews) { r, old in r.setValue("Bearer " + (old == nil ? "viejo" : "nuevo"), forHTTPHeaderField: "Authorization") }
    }
    private func read(_ t: AGUITransport) async throws -> [AGUIEvent] { var all: [AGUIEvent] = []; for try await e in t.run(.init(threadId: "t", runId: "r")) { all.append(e) }; return all }

    func testReadsEventsInOrderWithAccentsAndEmoji() async throws {
        let e = try await read(transport([(200, [:], sse)]))
        XCTAssertEqual(e.map(\.type), ["RUN_STARTED", "TEXT_MESSAGE_CONTENT", "RUN_FINISHED"]); XCTAssertEqual(e[1].string("delta"), "ñandú 🎬")
    }
    func testRenewsTheSessionOnlyOnce() async throws {
        _ = try await read(transport([(401, [:], "{}"), (200, [:], sse)]))
        XCTAssertEqual(Stub.asked.map { $0.value(forHTTPHeaderField: "Authorization") }, ["Bearer viejo", "Bearer nuevo"])
        do { _ = try await read(transport([(401, [:], "{}")], renews: false)); XCTFail("debía fallar") } catch let e as AGUITransport.HTTPError { XCTAssertEqual(e.status, 401) }
    }
    func testADeployIsRetriedAndARefusalIsNot() async throws {
        let ok = try await read(transport([(503, ["Retry-After": "0"], ""), (200, [:], sse)])); XCTAssertEqual(ok.count, 3)
        do { _ = try await read(transport([(409, [:], #"{"error":"run_active","message":"Sigo en lo anterior."}"#)])); XCTFail("debía fallar") }
        catch let e as AGUITransport.HTTPError { XCTAssertEqual(e.status, 409); XCTAssertEqual(e.code, "run_active"); XCTAssertEqual(e.said, "Sigo en lo anterior."); XCTAssertEqual(Stub.asked.count, 1) }
    }
}
