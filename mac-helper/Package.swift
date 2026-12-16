// swift-tools-version:5.9
import PackageDescription

let package = Package(
  name: "InfinitaryMacHelper",
  platforms: [.macOS(.v14)],
  targets: [
    .executableTarget(name: "InfinitaryMacHelper", path: "Sources/InfinitaryMacHelper")
  ]
)
