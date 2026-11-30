import Foundation

/// The per-install key every link the widget and the Live Activity open carries. `sleevesup://` is a
/// scheme any app can open, and the gate passes on the first face it sees, so the app acts only on a
/// link carrying this install's key. The key lives in the app group's defaults, which the extension
/// can read and no other app can.
enum LinkKey {

    private static let queryName = "k"
    private static let defaultsKey = "link_key"
    private static var defaults: UserDefaults? { UserDefaults(suiteName: RecordLocation.appGroup) }

    /// Makes the key if there is none. The app calls this at launch; the extension only reads it.
    static func ensure() {
        guard let defaults, defaults.string(forKey: defaultsKey) == nil else { return }
        defaults.set(UUID().uuidString, forKey: defaultsKey)
    }

    /// `url` carrying this install's key. Before the app has made one it is returned bare, which the
    /// app refuses, so a widget tapped before the first launch opens the app and nothing more.
    static func signed(_ url: URL) -> URL {
        guard let key = defaults?.string(forKey: defaultsKey),
              var components = URLComponents(url: url, resolvingAgainstBaseURL: false)
        else { return url }
        components.queryItems = [URLQueryItem(name: queryName, value: key)]
        return components.url ?? url
    }

    /// The link `url` opens with its key removed, or nil when it does not carry this install's key.
    static func verified(_ url: URL) -> URL? {
        guard let key = defaults?.string(forKey: defaultsKey),
              var components = URLComponents(url: url, resolvingAgainstBaseURL: false),
              components.queryItems == [URLQueryItem(name: queryName, value: key)]
        else { return nil }
        components.queryItems = nil
        return components.url
    }
}
