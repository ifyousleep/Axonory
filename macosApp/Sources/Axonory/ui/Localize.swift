import Foundation

/// Resolves a localization key from the app bundle's `Localizable.strings`, falling back to the English key.
func localized(_ key: String) -> String {
    #if SWIFT_PACKAGE
        Bundle.module.localizedString(forKey: key, value: key, table: nil)
    #else
        Bundle.main.localizedString(forKey: key, value: key, table: nil)
    #endif
}

/// Resolves a localized format string from `Localizable.strings` and formats it with the given arguments.
func localized(_ key: String, _ args: CVarArg...) -> String {
    String(format: localized(key), locale: Locale.current, arguments: args)
}
