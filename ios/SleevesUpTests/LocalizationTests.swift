import Foundation
import XCTest
@testable import SleevesUp

/// The languages the app ships beside English, and each one's strings as iOS reads them.
enum ShippedLanguages {
    static let translated = ["ar", "es", "hi"]

    static func bundle(_ language: String) throws -> Bundle {
        try XCTUnwrap(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)), language)
    }

    /// The language in Latin digits, as `AppLocale` numbers every one.
    static func locale(_ language: String) -> Locale { Locale(identifier: "\(language)@numbers=latn") }
}

/// Each translation as iOS reads it from the app's own `.lproj`: Android's unit letters and plural
/// forms, in Latin digits, and a value in every language for every key in the string catalogs.
final class LocalizationTests: XCTestCase {

    private func arabicBundle() throws -> Bundle { try ShippedLanguages.bundle("ar") }

    private var arabicLatin: Locale { ShippedLanguages.locale("ar") }

    /// The bundle's languages, Android's `values-*` folders and `translated` are one list.
    func testTheAppShipsAndroidsLanguages() throws {
        XCTAssertEqual(Set(Bundle.main.localizations).subtracting(["Base"]), Set(ShippedLanguages.translated + ["en"]))
        let res = AndroidResources.repository.appendingPathComponent("android/src/main/res")
        let folders = try FileManager.default.contentsOfDirectory(atPath: res.path).filter {
            $0.hasPrefix("values-")
                && FileManager.default.fileExists(atPath: res.appendingPathComponent("\($0)/strings.xml").path)
        }
        XCTAssertEqual(Set(folders), Set(ShippedLanguages.translated.map { "values-\($0)" }))
    }

    func testAppLocaleWritesLatinDigits() {
        XCTAssertEqual(AppLocale.current.numberingSystem, Locale.NumberingSystem("latn"))
    }

    func testAppLocaleKeepsTheDevicesRegion() {
        XCTAssertEqual(AppLocale.current.region, Locale.current.region)
    }

    /// As Android's `LatinDigitsTest` pins: a decimal comma in Spain, Latin digits in every language.
    func testAnAverageTakesTheLocalesDecimalMark() {
        XCTAssertEqual(ReportText.average(1.5, in: ShippedLanguages.locale("es_ES")), "1,5")
        XCTAssertEqual(ReportText.average(1.5, in: ShippedLanguages.locale("hi_IN")), "1.5")
        XCTAssertEqual(ReportText.average(1.5, in: ShippedLanguages.locale("ar_AE")), "1.5")
    }

    func testArabicDurationsUseAndroidsUnitLetters() throws {
        let bundle = try arabicBundle()
        let h = 2, m = 5, s = 3
        XCTAssertEqual(String(localized: "\(h)h \(m)m", bundle: bundle, locale: arabicLatin), "2 س 5 د")
        XCTAssertEqual(String(localized: "\(m)m \(s)s", bundle: bundle, locale: arabicLatin), "5 د 3 ث")
    }

    func testSpanishAndHindiUseAndroidsUnitsAndPlurals() throws {
        let h = 2, m = 5, none = 0, one = 1, many = 12
        let spanish = try ShippedLanguages.bundle("es"), es = ShippedLanguages.locale("es")
        XCTAssertEqual(String(localized: "\(h)h \(m)m", bundle: spanish, locale: es), "2 h 5 m")
        XCTAssertEqual(String(localized: "\(one) sessions", bundle: spanish, locale: es), "1 sesión")
        XCTAssertEqual(String(localized: "\(many) sessions", bundle: spanish, locale: es), "12 sesiones")
        let hindi = try ShippedLanguages.bundle("hi"), hi = ShippedLanguages.locale("hi")
        XCTAssertEqual(String(localized: "\(h)h \(m)m", bundle: hindi, locale: hi), "2 घं 5 मि")
        // Hindi's "one" covers zero too, so each must print its own number.
        XCTAssertEqual(String(localized: "\(none) days", bundle: hindi, locale: hi), "0 दिन")
        XCTAssertEqual(String(localized: "\(one) days", bundle: hindi, locale: hi), "1 दिन")
    }

    /// Every face `AppFont` can name is in the bundle under that name: a missing one falls back in silence.
    func testEveryBundledFaceLoads() {
        for family in ["Outfit", "Manrope", "IBMPlexSansArabic", "IBMPlexSansDevanagari"] {
            for weight in ["Regular", "Medium", "SemiBold", "Bold"] {
                XCTAssertNotNil(UIFont(name: "\(family)-\(weight)", size: 12), "\(family)-\(weight)")
            }
        }
    }

    /// The figures are the shared `DurationParts`, so these are the strings Android's
    /// `TimeFormatTest` pins for the same durations.
    func testDurationsMatchAndroid() {
        XCTAssertEqual(SessionText.short(45 * 60_000), "0h 45m")
        XCTAssertEqual(SessionText.short(3_600_000), "1h 0m")
        XCTAssertEqual(SessionText.live(45 * 60_000), "45m 0s")
        XCTAssertEqual(SessionText.live(3_605_000), "1h 0m")
    }

    func testArabicCountsTakeEveryPluralForm() throws {
        let bundle = try arabicBundle()
        let expected = [0: "0 يوم", 1: "يوم واحد", 2: "يومان", 3: "3 أيام", 11: "11 يومًا", 100: "100 يوم"]
        for (count, text) in expected {
            XCTAssertEqual(String(localized: "\(count) days", bundle: bundle, locale: arabicLatin), text, "\(count)")
        }
        let one = 1, many = 12
        XCTAssertEqual(String(localized: "\(one) sessions", bundle: bundle, locale: arabicLatin), "جلسة واحدة")
        XCTAssertEqual(String(localized: "\(many) sessions", bundle: bundle, locale: arabicLatin), "12 جلسة")
        let two = 2, few = 3
        XCTAssertEqual(String(localized: "\(two) sessions", bundle: bundle, locale: arabicLatin), "جلستان")
        XCTAssertEqual(String(localized: "\(few) sessions", bundle: bundle, locale: arabicLatin), "3 جلسات")
    }

    func testEveryCatalogKeyHasEveryLanguage() throws {
        for (key, entry) in try catalogEntries() {
            for language in ShippedLanguages.translated {
                XCTAssertNotNil(entry[language], "\(language): \(key)")
            }
        }
    }

    /// Android's XML quotes a value to keep its edge spaces; in the catalog the marks would be shown.
    func testNoCatalogValueIsWrappedInQuoteMarks() throws {
        for (key, entry) in try catalogEntries() {
            for value in values(in: entry) where value.count > 1 {
                XCTAssertFalse(value.hasPrefix("\"") && value.hasSuffix("\""), "\(key): \(value)")
            }
        }
    }

    /// Android words this sentence's counts apart from every other count: in Arabic two sessions take
    /// another ending here.
    func testTheMergePreviewReadsAsAndroidsDoes() throws {
        let arabicCategories = [1: "one", 2: "two", 3: "few", 12: "many"]
        for language in ["en"] + ShippedLanguages.translated {
            let folder = language == "en" ? "values" : "values-\(language)"
            let body = try XCTUnwrap(AndroidResources.strings(folder)["sync_preview_body"])
            let sessions = try AndroidResources.plural("sync_preview_sessions", folder)
            let habits = try AndroidResources.plural("sync_preview_habits", folder)
            for count in arabicCategories.keys {
                let category = language == "ar" ? arabicCategories[count]! : count == 1 ? "one" : "other"
                let expected = body
                    .replacingOccurrences(of: "%1$s", with: try XCTUnwrap(sessions[category]))
                    .replacingOccurrences(of: "%2$s", with: try XCTUnwrap(habits[category]))
                    .replacingOccurrences(of: "%d", with: "\(count)")
                XCTAssertEqual(
                    String(
                        localized: """
                        Your account adds \(count) sessions and \(count) habits to this device. \
                        Nothing here is removed.
                        """,
                        bundle: try ShippedLanguages.bundle(language), locale: ShippedLanguages.locale(language)
                    ),
                    expected, "\(language) \(count)"
                )
            }
        }
    }

    /// A date reads the same on both apps, since iOS's patterns are Android's in every language.
    func testDatePatternsAreAndroids() throws {
        let patterns = try AndroidResources.strings().filter { name, _ in
            name.hasPrefix("date_") && name.hasSuffix("_pattern")
        }
        XCTAssertFalse(patterns.isEmpty)
        for language in ShippedLanguages.translated {
            let bundle = try ShippedLanguages.bundle(language)
            let translated = try AndroidResources.strings("values-\(language)")
            for (name, english) in patterns {
                XCTAssertEqual(
                    bundle.localizedString(forKey: english, value: "missing", table: nil),
                    try XCTUnwrap(translated[name]), "\(language) \(name)"
                )
            }
        }
    }

    func testADateKeyReadsWithItsWeekday() {
        XCTAssertEqual(HistoryText.dateWithWeekday("2026-07-25"), "Saturday 25 Jul")
        XCTAssertEqual(HistoryText.dateWithWeekday("2026-02-30"), "2026-02-30")
    }

    func testADateReadsWithItsYearAndAMonthByItsName() throws {
        let date = try XCTUnwrap(Clock.localDate(key: "2026-07-25"))
        XCTAssertEqual(DateText.dateWithYear(date), "25 Jul 2026")
        XCTAssertEqual(DateText.monthYear(HistoryStore.Month(year: 2026, month: 7).kotlin), "July 2026")
    }

    /// Each key of both string catalogs, with its localizations by language.
    private func catalogEntries() throws -> [(key: String, localizations: [String: Any])] {
        try ["ios/Common/Localizable.xcstrings", "ios/SleevesUp/InfoPlist.xcstrings"].flatMap { path in
            let data = try Data(contentsOf: AndroidResources.repository.appendingPathComponent(path))
            let json = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
            let strings = try XCTUnwrap(json["strings"] as? [String: [String: Any]])
            XCTAssertFalse(strings.isEmpty)
            return strings.map { ($0.key, $0.value["localizations"] as? [String: Any] ?? [:]) }
        }
    }

    /// Every value under `node`, its plural forms and substitutions included.
    private func values(in node: [String: Any]) -> [String] {
        node.flatMap { name, child -> [String] in
            if name == "value", let text = child as? String { return [text] }
            return (child as? [String: Any]).map(values(in:)) ?? []
        }
    }
}
