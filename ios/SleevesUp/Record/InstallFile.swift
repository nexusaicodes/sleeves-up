import Foundation

/// A small key-value store in one file of Application Support, excluded from backup, as Android keeps
/// its `device` and `onboarding` stores out of every backup and transfer: `UserDefaults` is always
/// backed up, and what these hold is true of this install alone.
///
/// Values are read once and written whole at every change. A write that fails (a full disk) keeps the
/// value for the life of the process.
final class InstallFile {

    /// Nil keeps the values in memory only, for tests.
    private let url: URL?
    private var values: [String: Any]

    /// The file's values, or none when it does not exist or holds no property list. Throws when the
    /// file is there and cannot be read (before the first unlock after a restart), which must never
    /// pass for a fresh install.
    init(url: URL?) throws {
        self.url = url
        guard let url, FileManager.default.fileExists(atPath: url.path) else {
            values = [:]
            return
        }
        let data = try Data(contentsOf: url)
        values = (try? PropertyListSerialization.propertyList(from: data, format: nil)) as? [String: Any] ?? [:]
    }

    /// The store named `name` in the app's own Application Support.
    static func named(_ name: String) throws -> InstallFile {
        try InstallFile(url: RecordLocation.legacyFolder().appendingPathComponent(name + ".plist"))
    }

    static func inMemory() -> InstallFile {
        // Only reading an existing file throws.
        try! InstallFile(url: nil)
    }

    func string(_ key: String) -> String? { values[key] as? String }

    func int64(_ key: String) -> Int64? { (values[key] as? NSNumber)?.int64Value }

    func bool(_ key: String) -> Bool { values[key] as? Bool ?? false }

    /// Sets `key`, or removes it when `value` is nil.
    func set(_ value: Any?, for key: String) {
        values[key] = value
        save()
    }

    func remove(_ keys: [String]) {
        for key in keys { values[key] = nil }
        save()
    }

    private func save() {
        guard var url,
              let data = try? PropertyListSerialization.data(fromPropertyList: values, format: .binary, options: 0),
              (try? data.write(to: url, options: .atomic)) != nil
        else { return }
        // An atomic write replaces the file, and its exclusion with it.
        url.excludeFromBackup()
    }
}

extension URL {
    /// Keeps the file out of iCloud and computer backups.
    mutating func excludeFromBackup() {
        var resources = URLResourceValues()
        resources.isExcludedFromBackup = true
        try? setResourceValues(resources)
    }
}
