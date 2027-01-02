import Foundation

/// Where the record lives: the app group's container, which the widget extension can read, so the
/// home-screen widget states what the record holds.
enum RecordLocation {

    /// The app group the app and its widget extension share. Permanent once uploaded to Apple.
    static let appGroup = "group.com.nexusai.sleevesup"

    static let fileName = "record.sqlite"

    /// How long a connection waits on another's lock before failing: the app writes while the widget
    /// may be reading, and an immediate failure there would turn a passed gate into a lost write.
    static let busyTimeout: TimeInterval = 2

    /// The folder holding the record: Application Support inside the app group's container, or the
    /// app's own when the build carries no app group entitlement (the record still opens, and the
    /// widget then finds nothing).
    static func folder(fileManager: FileManager = .default) throws -> URL {
        let folder: URL
        if let group = fileManager.containerURL(forSecurityApplicationGroupIdentifier: appGroup) {
            folder = group.appendingPathComponent("Library/Application Support", isDirectory: true)
        } else {
            folder = try appSupport(fileManager: fileManager)
        }
        try fileManager.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    /// The app's own Application Support, for what belongs to this install alone.
    static func appSupport(fileManager: FileManager = .default) throws -> URL {
        try fileManager.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
    }
}

extension URL {
    /// Keeps the file out of iCloud and computer backups.
    mutating func excludeFromBackup() throws {
        var resources = URLResourceValues()
        resources.isExcludedFromBackup = true
        try setResourceValues(resources)
    }
}
