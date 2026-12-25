import Foundation

/// Resolves a localization key from the app bundle's `Localizable.strings`, falling back to the English key.
func localized(_ key: String) -> String {
    Bundle.main.localizedString(forKey: key, value: key, table: nil)
}
