import CommonCrypto
import CryptoKit
import Foundation
import Network

struct SyncError: LocalizedError {
    let errorDescription: String?
    init(_ text: String) { errorDescription = text }
}

/// A value that a system callback is allowed to change.
final class Box<T>: @unchecked Sendable {
    var value: T
    init(_ value: T) { self.value = value }
}

/// Encrypted connection to the Pixel. Mirrors Crypto.java.
final class Link {
    private let conn: NWConnection
    private var sendKey = SymmetricKey(size: .bits256)
    private var recvKey = SymmetricKey(size: .bits256)
    private var sendCount: UInt64 = 0
    private var recvCount: UInt64 = 0

    init(endpoint: NWEndpoint) {
        conn = NWConnection(to: endpoint, using: .tcp)
    }

    func close() { conn.cancel() }

    func open(code: String) async throws {
        let master = try Self.masterKey(code)
        try await withCheckedThrowingContinuation { (c: CheckedContinuation<Void, Error>) in
            let finished = Box(false)
            conn.stateUpdateHandler = { state in
                guard !finished.value else { return }
                switch state {
                case .ready: finished.value = true; c.resume()
                case .failed(let e): finished.value = true; c.resume(throwing: e)
                case .cancelled: finished.value = true; c.resume(throwing: SyncError("Cancelled"))
                default: break
                }
            }
            conn.start(queue: .global(qos: .userInitiated))
        }
        var rng = SystemRandomNumberGenerator()
        let client = Data((0..<16).map { _ in UInt8.random(in: 0...255, using: &rng) })
        try await raw(Data("PXS1".utf8) + client)
        let server = try await receive(16)
        sendKey = Self.derive(master, "c2s", client, server)
        recvKey = Self.derive(master, "s2c", client, server)
    }

    static func masterKey(_ code: String) throws -> Data {
        let clean = code.uppercased().filter { $0.isASCII && ($0.isLetter || $0.isNumber) }
        let salt = Array("pixsync-v1".utf8)
        var out = [UInt8](repeating: 0, count: 32)
        let status = CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), clean, clean.utf8.count,
                                          salt, salt.count, CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                                          100_000, &out, out.count)
        guard status == kCCSuccess else { throw SyncError("Couldn't create the key") }
        return Data(out)
    }

    private static func derive(_ master: Data, _ label: String, _ c: Data, _ s: Data) -> SymmetricKey {
        let mac = HMAC<SHA256>.authenticationCode(for: Data(label.utf8) + c + s, using: SymmetricKey(data: master))
        return SymmetricKey(data: Data(mac))
    }

    private static func nonce(_ count: UInt64) throws -> AES.GCM.Nonce {
        var bytes = Data(repeating: 0, count: 4)
        withUnsafeBytes(of: count.bigEndian) { bytes.append(contentsOf: $0) }
        return try AES.GCM.Nonce(data: bytes)
    }

    private func raw(_ data: Data) async throws {
        try await withCheckedThrowingContinuation { (c: CheckedContinuation<Void, Error>) in
            conn.send(content: data, completion: .contentProcessed { error in
                if let error { c.resume(throwing: error) } else { c.resume() }
            })
        }
    }

    private func receive(_ count: Int) async throws -> Data {
        try await withCheckedThrowingContinuation { (c: CheckedContinuation<Data, Error>) in
            conn.receive(minimumIncompleteLength: count, maximumLength: count) { data, _, _, error in
                if let error { c.resume(throwing: error) }
                else if let data, data.count == count { c.resume(returning: data) }
                else { c.resume(throwing: SyncError("Connection closed. Check the pairing code.")) }
            }
        }
    }

    func write(type: UInt8, _ payload: Data) async throws {
        var plain = Data([type])
        plain.append(payload)
        let box = try AES.GCM.seal(plain, using: sendKey, nonce: Self.nonce(sendCount))
        sendCount += 1
        var length = UInt32(box.ciphertext.count + box.tag.count).bigEndian
        var frame = Data(bytes: &length, count: 4)
        frame.append(box.ciphertext)
        frame.append(box.tag)
        try await raw(frame)
    }

    func read() async throws -> (type: UInt8, body: Data) {
        let header = try await receive(4)
        let length = header.reduce(0) { $0 << 8 | Int($1) }
        guard length >= 17, length <= 2 * 1024 * 1024 else { throw SyncError("Bad data from Pixel") }
        let data = try await receive(length)
        let box = try AES.GCM.SealedBox(nonce: Self.nonce(recvCount),
                                        ciphertext: data.prefix(length - 16), tag: data.suffix(16))
        let plain = try AES.GCM.open(box, using: recvKey)
        recvCount += 1
        return (plain.first ?? 0, Data(plain.dropFirst()))
    }

    func send(_ message: [String: Any]) async throws {
        try await write(type: 0, JSONSerialization.data(withJSONObject: message))
    }

    func message() async throws -> [String: Any] {
        let frame = try await read()
        guard frame.type == 0,
              let object = try JSONSerialization.jsonObject(with: frame.body) as? [String: Any]
        else { throw SyncError("Unexpected data from Pixel") }
        return object
    }
}
