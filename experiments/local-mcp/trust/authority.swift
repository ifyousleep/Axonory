import Foundation
import CryptoKit

// Single test run. Only the trusted fixture driver owns this pipe.
let key = P256.Signing.PrivateKey()
var current: (epoch: UInt64, pair: String)?
func emit(_ line: String) {
    print(line)
    fflush(stdout)
}
func hex(_ s: String, _ count: Int) -> Bool {
    s.utf8.count == count && s.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) }
}

emit(key.publicKey.x963Representation.base64EncodedString())
while let line = readLine() {
    let parts = line.components(separatedBy: " ")
    if parts.count == 4, parts[0] == "approve", let n = UInt64(parts[1]),
       n > (current?.epoch ?? 0), hex(parts[2], 40), hex(parts[3], 40) {
        current = (n, parts[2] + parts[3])
        emit("accepted")
    } else if parts.count == 2, parts[0] == "challenge", hex(parts[1], 64),
              let active = current {
        let message = "lab1/" + String(format: "%016llx", active.epoch) + active.pair + parts[1]
        let signature = try key.signature(for: Data(message.utf8))
        emit(message + signature.derRepresentation.base64EncodedString())
    } else {
        emit("denied")
    }
}
