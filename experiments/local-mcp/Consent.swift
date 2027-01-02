import AppKit

// One dialog per decision. Only the trusted lab supervisor reads stdout.
let app = NSApplication.shared
app.setActivationPolicy(.accessory)
let alert = NSAlert()
let action = CommandLine.arguments[1]
if action == "revoke" {
    alert.messageText = "Axonory · Чтение разрешено"
    alert.informativeText = "Только тестовые данные до отключения или 15 минут без чтения. Проверьте результат в Codex, затем отзовите доступ."
    alert.addButton(withTitle: "Отозвать доступ")
} else {
    guard action.range(of: "^[0-9]{6}$", options: .regularExpression) != nil else { exit(1) }
    alert.messageText = "Axonory · Код \(action)"
    alert.informativeText = """
    Сверьте все шесть цифр с результатом pair_axonory в Codex. Если кода нет или он отличается, откажите.

    Только поиск и чтение вымышленных заметок, списков проектов, задач и входящих. Без записи и доступа к хранилищу. Результаты могут попасть в модель.

    Одно подключение, до 15 минут без чтения. На решение есть 60 секунд с момента запроса.
    """
    alert.addButton(withTitle: "Отказать")
    alert.addButton(withTitle: "Разрешить чтение")
}
app.activate(ignoringOtherApps: true)
let decision = alert.runModal()
print(action == "revoke" ? "R" : decision == .alertSecondButtonReturn ? "A" : "D")
