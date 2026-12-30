// swift-tools-version: 5.9
// Las piezas nativas de ghostykit para iPhone y Mac. Va en la raíz porque SwiftPM lo pide ahí; el código vive en packages/ios.
import PackageDescription

let package = Package(
    name: "ghostykit",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "GhostykitAGUI", targets: ["GhostykitAGUI"]),
        .library(name: "GhostykitText", targets: ["GhostykitText"]),
        .library(name: "GhostykitCalendar", targets: ["GhostykitCalendar"]),
    ],
    dependencies: [.package(url: "https://github.com/gonzalezreal/swift-markdown-ui", from: "2.4.0")],
    targets: [
        .target(name: "GhostykitAGUI", path: "packages/ios/Sources/GhostykitAGUI"),
        .target(name: "GhostykitText", dependencies: [.product(name: "MarkdownUI", package: "swift-markdown-ui")], path: "packages/ios/Sources/GhostykitText"),
        .target(name: "GhostykitCalendar", path: "packages/ios/Sources/GhostykitCalendar"),
        .testTarget(name: "GhostykitTests", dependencies: ["GhostykitAGUI", "GhostykitText"], path: "packages/ios/Tests/GhostykitTests"),
    ]
)
