import Foundation
import VaultCore

// The macOS step of scripts/sync-exchange.sh: opens what Tink has just sealed and answers under the same recovery key.
guard CommandLine.arguments.count == 2 else { fatalError("Usage: ExchangeTest <folder>") }
let folder = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
let primitives = CryptoKitPrimitives()
let text = try String(contentsOf: folder.appendingPathComponent("android.txt"), encoding: .utf8)
try SyncCryptoContract.shared.readExchange(primitives: primitives, device: "android", text: text)
let answer = try SyncCryptoContract.shared.answerExchange(primitives: primitives, device: "macos", text: text)
try answer.write(to: folder.appendingPathComponent("macos.txt"), atomically: true, encoding: .utf8)
