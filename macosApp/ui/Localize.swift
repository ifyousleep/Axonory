import Foundation

/// Resolves a localization key from the app bundle's `Localizable.strings`, falling back to the English key.
func localized(_ key: String) -> String {
    Bundle.main.localizedString(forKey: key, value: key, table: nil)
}

/// Resolves a localized format string from `Localizable.strings` and formats it with the given arguments.
func localized(_ key: String, _ args: CVarArg...) -> String {
    String(format: localized(key), locale: Locale.current, arguments: args)
}
