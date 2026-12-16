import AppKit
import ApplicationServices
import Foundation
import ScreenCaptureKit

// A line-delimited JSON server on a Unix socket Infinitary names with --socket.
// The helper is launched as its own app (never as Infinitary's child), so macOS
// attributes Accessibility and Screen Recording to it and not to Infinitary.
// It never moves the pointer and never raises a window: it reads and acts
// through the accessibility tree. It quits when --parent's process ends.

let maxNodes = 400
let maxDepth = 8

var client: Int32 = -1

func reply(_ id: Any, _ fields: [String: Any]) {
  var out = fields
  out["id"] = id
  guard var data = try? JSONSerialization.data(withJSONObject: out) else { return }
  data.append(10)
  _ = data.withUnsafeBytes { write(client, $0.baseAddress, data.count) }
}

func fail(_ id: Any, _ message: String) { reply(id, ["ok": false, "error": message]) }

func attr(_ element: AXUIElement, _ name: String) -> AnyObject? {
  var value: CFTypeRef?
  guard AXUIElementCopyAttributeValue(element, name as CFString, &value) == .success else { return nil }
  return value
}

func children(_ element: AXUIElement) -> [AXUIElement] {
  (attr(element, kAXChildrenAttribute) as? [AXUIElement]) ?? []
}

func role(_ element: AXUIElement) -> String { (attr(element, kAXRoleAttribute) as? String) ?? "" }

/// The longest label, in UTF-16 units: the Node side limits length by the same count.
func clip(_ text: String) -> String {
  var units = 0
  var out = ""
  for character in text {
    units += character.utf16.count
    if units > 120 { break }
    out.append(character)
  }
  return out
}

func label(_ element: AXUIElement) -> String {
  for name in [kAXTitleAttribute, kAXDescriptionAttribute, kAXValueAttribute] {
    if let text = attr(element, name) as? String, !text.isEmpty { return clip(text) }
  }
  return ""
}

/// The process --parent names, and any app with Infinitary's bundle id: the helper never
/// drives Infinitary's own window, whose approval buttons are the person's alone to press.
var parentPid: Int32 = -1
let infinitaryBundleId = "com.getinfinitary.infinitary"

func findApp(_ name: String) -> NSRunningApplication? {
  let apps = NSWorkspace.shared.runningApplications.filter {
    $0.activationPolicy == .regular && $0.processIdentifier != parentPid
      && $0.bundleIdentifier != infinitaryBundleId
  }
  return apps.first { $0.bundleIdentifier == name }
    ?? apps.first { $0.localizedName?.caseInsensitiveCompare(name) == .orderedSame }
}

/// An element is named by the child indexes from its app: "0.2.1".
func resolve(_ app: AXUIElement, _ path: String) -> AXUIElement? {
  var element = app
  if path.isEmpty { return element }
  for part in path.split(separator: ".") {
    guard let index = Int(part) else { return nil }
    let kids = children(element)
    guard kids.indices.contains(index) else { return nil }
    element = kids[index]
  }
  return element
}

func walk(_ element: AXUIElement, _ path: String, _ depth: Int, _ lines: inout [String]) {
  if lines.count >= maxNodes { return }
  let text = label(element)
  lines.append(
    "\(String(repeating: "  ", count: depth))[\(path.isEmpty ? "app" : path)] \(role(element))"
      + (text.isEmpty ? "" : " \"\(text)\""))
  if depth >= maxDepth { return }
  for (index, kid) in children(element).enumerated() {
    walk(kid, path.isEmpty ? "\(index)" : "\(path).\(index)", depth + 1, &lines)
  }
}

func screenshot(_ pid: pid_t) -> String? {
  let done = DispatchSemaphore(value: 0)
  var png: String?
  Task {
    defer { done.signal() }
    guard let content = try? await SCShareableContent.current,
      let window = content.windows.first(where: { $0.owningApplication?.processID == pid && $0.isOnScreen })
    else { return }
    let config = SCStreamConfiguration()
    config.width = Int(window.frame.width * 2)
    config.height = Int(window.frame.height * 2)
    guard
      let image = try? await SCScreenshotManager.captureImage(
        contentFilter: SCContentFilter(desktopIndependentWindow: window), configuration: config)
    else { return }
    png = NSBitmapImageRep(cgImage: image).representation(using: .png, properties: [:])?
      .base64EncodedString()
  }
  done.wait()
  return png
}

func handle(_ request: [String: Any]) {
  let id = request["id"] ?? 0
  guard let op = request["op"] as? String else { return fail(id, "A request needs an op.") }
  let trusted = AXIsProcessTrusted()
  switch op {
  case "status":
    let apps = NSWorkspace.shared.runningApplications
      .filter { $0.activationPolicy == .regular }
      .map { "\($0.localizedName ?? "?") (\($0.bundleIdentifier ?? "no id"))" }
    reply(id, [
      "ok": true, "accessibility": trusted, "screenRecording": CGPreflightScreenCaptureAccess(),
      "apps": apps,
    ])
  case "request_access":
    // The only call that raises a macOS dialog; the person answers it themselves.
    let options = [kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String: true] as CFDictionary
    _ = AXIsProcessTrustedWithOptions(options)
    _ = CGRequestScreenCaptureAccess()
    reply(id, ["ok": true, "accessibility": AXIsProcessTrusted(), "screenRecording": CGPreflightScreenCaptureAccess()])
  case "stop":
    reply(id, ["ok": true])
    exit(0)
  case "observe", "screenshot", "press", "type":
    guard let name = request["app"] as? String, let running = findApp(name) else {
      return fail(id, "No running app answers to that name or bundle id.")
    }
    guard trusted else { return fail(id, "Accessibility is off for the helper in System Settings.") }
    let app = AXUIElementCreateApplication(running.processIdentifier)
    if op == "observe" {
      var lines: [String] = []
      walk(app, "", 0, &lines)
      return reply(id, ["ok": true, "text": lines.joined(separator: "\n")])
    }
    if op == "screenshot" {
      guard CGPreflightScreenCaptureAccess() else {
        return fail(id, "Screen Recording is off for the helper in System Settings.")
      }
      guard let png = screenshot(running.processIdentifier) else {
        return fail(id, "That app has no window on screen to picture.")
      }
      return reply(id, ["ok": true, "png": png])
    }
    guard let path = request["element"] as? String, let element = resolve(app, path) else {
      return fail(id, "That element is gone; observe the app again.")
    }
    // A path can shift between looks; the role and label it was seen with must still match.
    guard role(element) == (request["role"] as? String ?? ""),
      label(element) == (request["label"] as? String ?? "")
    else {
      return fail(id, "That element changed since it was observed; observe the app again.")
    }
    if op == "press" {
      let result = AXUIElementPerformAction(element, kAXPressAction as CFString)
      return result == .success ? reply(id, ["ok": true, "text": "Pressed."]) : fail(id, "The element did not accept a press (\(result.rawValue)).")
    }
    guard let text = request["text"] as? String else { return fail(id, "Typing needs text.") }
    var settable: DarwinBoolean = false
    AXUIElementIsAttributeSettable(element, kAXValueAttribute as CFString, &settable)
    guard settable.boolValue else { return fail(id, "That element does not take typed text.") }
    let result = AXUIElementSetAttributeValue(element, kAXValueAttribute as CFString, text as CFString)
    result == .success ? reply(id, ["ok": true, "text": "Typed."]) : fail(id, "The element refused the text (\(result.rawValue)).")
  default:
    fail(id, "Unknown op \(op).")
  }
}

/// This helper's own signing team, read once. `.some(nil)` is an unsigned development build,
/// which no shipped app is; `nil` means the reading failed, and then every caller is refused.
let ownTeam: String?? = {
  var me: SecCode?
  guard SecCodeCopySelf([], &me) == errSecSuccess, let me = me else { return nil }
  var staticCode: SecStaticCode?
  guard SecCodeCopyStaticCode(me, [], &staticCode) == errSecSuccess, let staticCode = staticCode else { return nil }
  var info: CFDictionary?
  guard SecCodeCopySigningInformation(staticCode, SecCSFlags(rawValue: kSecCSSigningInformation), &info) == errSecSuccess
  else { return nil }
  return .some((info as? [String: Any])?[kSecCodeInfoTeamIdentifier as String] as? String)
}()

/// Whether the process on the other end of `fd` is Infinitary's own signed app. The caller is
/// named by the socket's audit token, which cannot be reused by a later process the way a pid
/// can. A signed helper requires the caller to carry its own team. An unsigned development
/// helper has no team to compare, so it accepts only the process it was started for.
func callerIsInfinitary(_ fd: Int32) -> Bool {
  var token = audit_token_t()
  var size = socklen_t(MemoryLayout<audit_token_t>.size)
  guard getsockopt(fd, 0 /* SOL_LOCAL */, 0x006 /* LOCAL_PEERTOKEN */, &token, &size) == 0 else { return false }
  guard let team = ownTeam else { return false }
  guard let teamId = team else { return parentPid > 0 && Int32(bitPattern: token.val.5) == parentPid }
  let requirementText =
    "identifier \"\(infinitaryBundleId)\" and anchor apple generic and certificate leaf[subject.OU] = \"\(teamId)\""
  var requirement: SecRequirement?
  guard SecRequirementCreateWithString(requirementText as CFString, [], &requirement) == errSecSuccess else { return false }
  let attributes = [kSecGuestAttributeAudit: Data(bytes: &token, count: MemoryLayout<audit_token_t>.size)] as CFDictionary
  var guest: SecCode?
  guard SecCodeCopyGuestWithAttributes(nil, attributes, [], &guest) == errSecSuccess, let guest = guest else { return false }
  return SecCodeCheckValidity(guest, [], requirement) == errSecSuccess
}

func serve(_ path: String) {
  let listener = socket(AF_UNIX, SOCK_STREAM, 0)
  var address = sockaddr_un()
  address.sun_family = sa_family_t(AF_UNIX)
  let bytes = Array(path.utf8CString)
  guard bytes.count <= MemoryLayout.size(ofValue: address.sun_path) else { exit(2) }
  withUnsafeMutableBytes(of: &address.sun_path) { $0.copyBytes(from: bytes.map { UInt8(bitPattern: $0) }) }
  unlink(path)
  let bound = withUnsafePointer(to: &address) {
    $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(listener, $0, socklen_t(MemoryLayout<sockaddr_un>.size)) }
  }
  guard bound == 0, listen(listener, 1) == 0 else { exit(2) }
  chmod(path, 0o600)
  while true {
    client = accept(listener, nil, nil)
    if client < 0 { continue }
    // Anyone who can reach the socket is not thereby allowed to drive apps: only Infinitary is.
    guard callerIsInfinitary(client) else {
      close(client)
      continue
    }
    var pending = Data()
    var chunk = [UInt8](repeating: 0, count: 65536)
    while true {
      let count = read(client, &chunk, chunk.count)
      if count <= 0 { break }
      pending.append(contentsOf: chunk[0..<count])
      while let newline = pending.firstIndex(of: 10) {
        let line = pending[pending.startIndex..<newline]
        pending.removeSubrange(pending.startIndex...newline)
        if let request = try? JSONSerialization.jsonObject(with: line) as? [String: Any] { handle(request) }
      }
    }
    close(client)
  }
}

let arguments = CommandLine.arguments
guard let socketAt = arguments.firstIndex(of: "--socket"), arguments.indices.contains(socketAt + 1) else {
  FileHandle.standardError.write(Data("Usage: InfinitaryMacHelper --socket <path> [--parent <pid>]\n".utf8))
  exit(64)
}
if let parentAt = arguments.firstIndex(of: "--parent"), arguments.indices.contains(parentAt + 1),
  let parent = Int32(arguments[parentAt + 1])
{
  parentPid = parent
  // A helper left behind by a closed Infinitary would keep its permissions in use.
  Thread.detachNewThread {
    while kill(parent, 0) == 0 { sleep(2) }
    exit(0)
  }
}
// The socket is served off the main thread so the main run loop can run: NSWorkspace
// refreshes its list of running apps only there.
Thread.detachNewThread { serve(arguments[socketAt + 1]) }
RunLoop.main.run()
