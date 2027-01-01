import Foundation
import VaultCore

// Measures the core on real files of this Mac: Bench <notes> <rounds> <own words>. Works in a folder of its own that is removed afterwards.
let arguments = CommandLine.arguments.dropFirst().compactMap { Int32($0) }
let size = arguments.first ?? 1000
let rounds = arguments.dropFirst().first ?? 3
let words = arguments.dropFirst(2).first ?? 0
func realTemporaryDirectory() -> URL {
    let raw = FileManager.default.temporaryDirectory.path
    guard let resolved = realpath(raw, nil) else { return URL(fileURLWithPath: raw, isDirectory: true) }
    defer { free(resolved) }
    return URL(fileURLWithPath: String(cString: resolved), isDirectory: true)
}

let base = realTemporaryDirectory()
    .appendingPathComponent("axonory-bench-" + UUID().uuidString)
let drafts = base.appendingPathComponent("private/drafts")
let target = base.appendingPathComponent("Большое")
try FileManager.default.createDirectory(at: drafts, withIntermediateDirectories: true)

func run() throws {
    let vault = try FolderFiles.create(at: target, drafts: drafts).0
    let large = LargeVault(size: size, words: words)
    for folder in large.directories {
        try FileManager.default.createDirectory(at: target.appendingPathComponent(folder), withIntermediateDirectories: true)
    }
    var bytes = 0
    for (name, text) in large.files(identity: vault.identity, digest: { sha256($0) }) {
        let url = target.appendingPathComponent(name.hasPrefix("/") ? String(name.dropFirst()) : ".axonory/" + name)
        let data = name.hasSuffix(".bin") ? Data(base64Encoded: text)! : Data(text.utf8)
        bytes += data.count
        if name == "index" { print("registry: \(data.count / 1024) KiB") }
        try data.write(to: url)
    }
    print("notes: \(size), own words: \(words), files: \(bytes / 1024) KiB, rounds: \(rounds). Median and p95, ms")
    Thread.sleep(forTimeInterval: 3)  // files that have just been written are always read again
    var before = rusage()
    getrusage(RUSAGE_SELF, &before)
    let start = Date()
    print(VaultBenchmark(rounds: rounds, heap: nil) { try! FolderFiles.open(target, drafts: drafts).0 }.run())
    var after = rusage()
    getrusage(RUSAGE_SELF, &after)
    func cpu(_ u: rusage) -> Int { Int(u.ru_utime.tv_sec + u.ru_stime.tv_sec) }
    print(
        "CPU: \(cpu(after) - cpu(before)) s of \(Int(Date().timeIntervalSince(start))) s, peak memory: \(after.ru_maxrss / 1_048_576) MiB")
}

let result = Result { try run() }
try? FileManager.default.removeItem(at: base)
try result.get()
