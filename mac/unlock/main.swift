// Leitstand Unlock: types the Mac's password at the lock screen, nowhere else.
//
// A program of its own, so that the accessibility permission goes to this alone and not to the Python that runs the
// helper (then every Python script could press keys). It looks before every key that the screen is locked.
//
// Started by the helper with the path of a socket. One JSON line comes in, one goes out:
//   {"do":"check"} · {"do":"setup"} (asks for the permission and waits) · {"do":"unlock","text":"…"}
//   {"result":"ok" | "no_permission" | "not_locked" | "still_locked" | "failed"}
// The text is never written, logged or put on a command line.
import AppKit
import ApplicationServices
import IOKit.pwr_mgt

func locked() -> Bool {
    (CGSessionCopyCurrentDictionary() as? [String: Any])?["CGSSessionScreenIsLocked"] as? Bool ?? false
}

func wait(_ seconds: Double, until ok: () -> Bool) -> Bool {
    let end = Date().addingTimeInterval(seconds)
    while Date() < end {
        if ok() { return true }
        usleep(50_000)
    }
    return ok()
}

func type(_ text: String) -> String {
    let source = CGEventSource(stateID: .hidSystemState)
    func key(_ code: CGKeyCode, _ character: String?) -> Bool {
        for down in [true, false] {
            guard let event = CGEvent(keyboardEventSource: source, virtualKey: code, keyDown: down) else { return false }
            event.flags = []
            if let character {
                let units = Array(character.utf16)
                event.keyboardSetUnicodeString(stringLength: units.count, unicodeString: units)
            }
            event.post(tap: .cghidEventTap)
        }
        usleep(15_000)
        return true
    }
    for character in text {
        guard locked() else { return "not_locked" }
        guard key(49, String(character)) else { return "failed" }
    }
    guard locked() else { return "not_locked" }
    return key(36, nil) ? "ok" : "failed"
}

func unlock(_ text: String) -> String {
    guard locked() else { return "not_locked" }
    guard AXIsProcessTrusted() else { return "no_permission" }
    var id: IOPMAssertionID = 0
    IOPMAssertionDeclareUserActivity("Leitstand" as CFString, kIOPMUserActiveLocal, &id)
    _ = wait(5) { CGDisplayIsAsleep(CGMainDisplayID()) == 0 }
    usleep(1_500_000)   // the password field needs a moment
    let typed = type(text)
    guard typed == "ok" else { return typed }
    return wait(10) { !locked() } ? "ok" : "still_locked"
}

func setup() -> String {
    let ask = [kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String: true] as CFDictionary
    if AXIsProcessTrustedWithOptions(ask) { return "ok" }
    return wait(180) { AXIsProcessTrusted() } ? "ok" : "no_permission"
}

func connect(_ path: String) -> Int32? {
    var address = sockaddr_un()
    address.sun_family = sa_family_t(AF_UNIX)
    let bytes = Array(path.utf8)
    guard bytes.count < MemoryLayout.size(ofValue: address.sun_path) else { return nil }
    withUnsafeMutableBytes(of: &address.sun_path) { $0.copyBytes(from: bytes) }
    let fd = socket(AF_UNIX, SOCK_STREAM, 0)
    guard fd >= 0 else { return nil }
    let size = socklen_t(MemoryLayout<sockaddr_un>.size)
    let ok = withUnsafePointer(to: &address) {
        $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { Darwin.connect(fd, $0, size) == 0 }
    }
    return ok ? fd : nil
}

guard CommandLine.arguments.count == 2, let fd = connect(CommandLine.arguments[1]) else { exit(2) }
signal(SIGPIPE, SIG_IGN)
let channel = FileHandle(fileDescriptor: fd)
var line = Data()
while !line.contains(10), line.count < 4096 {
    let more = channel.availableData
    if more.isEmpty { break }
    line.append(more)
}
let request = (try? JSONSerialization.jsonObject(with: line)) as? [String: Any]
let result: String
switch request?["do"] as? String {
case "check": result = AXIsProcessTrusted() ? "ok" : "no_permission"
case "setup": result = setup()
case "unlock": result = (request?["text"] as? String).map(unlock) ?? "failed"
default: result = "failed"
}
let answer = Array("{\"result\":\"\(result)\"}\n".utf8)
_ = write(fd, answer, answer.count)
