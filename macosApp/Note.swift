import SwiftUI
import VaultCore

private extension Property {
    var words: String {
        switch self {
        case let value as Property.Scalar: value.value
        case let list as Property.Sequence: list.values.joined(separator: ", ")
        case let map as Property.Mapping: map.values.keys.sorted().map { "\($0): \(map.values[$0]!.words)" }.joined(separator: ", ")
        default: "Не распознано"
        }
    }
}

/// The open file: where it lies, how its text is kept, its properties and the text itself.
struct NoteView: View {
    let editor: Editor
    let doc: VaultCore.Document
    var column: FocusState<Column?>.Binding
    @AppStorage("textSize") private var size = TextSize.normal
    @AppStorage("properties") private var unfolded = false
    @State private var loss: Loss?

    /// The two answers that destroy a text.
    private enum Loss { case draft, disk }

    var body: some View {
        let session = editor.notes.opened, path = Exact(doc.id.path), text = editor.writer.draft
        VStack(alignment: .leading, spacing: 0) {
            bar
            Divider()
            properties
            notice
            // A view on its way out is updated once more and must not take the text of the next note.
            PlainText(text: Binding(get: { session == editor.notes.opened ? editor.writer.draft : text }, set: { editor.notes.edit($0, session: session) }), label: "Текст заметки",
                      editable: editor.writer.idle,
                      page: Page(size: doc.source ? size - 2 : size, source: doc.source, mark: editor.notes.marks[path]) {
                          if session == editor.notes.opened { editor.notes.marks[path] = $0 }
                      }, accepts: { editor.writer.idle && session == editor.notes.opened }) {
                editor.session.wanted = .list
            }
            .focused(column, equals: .detail)
            .overlay(alignment: .topLeading) {
                if editor.writer.draft.isEmpty {
                    Text("Начните писать").font(.system(size: size)).foregroundStyle(.tertiary)
                        .padding(.leading, 24).padding(.top, 18).allowsHitTesting(false).accessibilityHidden(true)
                }
            }
            .id(session)
        }
        .background(Color(nsColor: .textBackgroundColor))
        .onChange(of: session) { loss = nil }
        .alert(loss == .draft ? "Закрыть без записи?" : doc.missing ? "Убрать запись о заметке?" : "Взять версию с диска?",
               isPresented: Binding(get: { loss != nil }, set: { if !$0 { loss = nil } }), presenting: loss) { loss in
            Button(loss == .draft ? "Закрыть" : doc.missing ? "Убрать" : "Взять с диска", role: .destructive) {
                if loss == .draft { editor.navigator.discard() } else { editor.notes.settle(keepMine: false, session: session) }
            }
            Button("Отмена", role: .cancel) {}
        } message: { loss in
            Text(loss == .draft ? "Правки после последнего записанного черновика будут потеряны."
                : doc.missing ? "Файла на диске нет. Запись о заметке исчезнет из хранилища"
                    + (own ? " вместе с вашим черновиком. Чтобы оставить текст, сохраните его отдельно." : ".")
                : "Ваш черновик этой заметки будет удалён. Чтобы оставить оба текста, сохраните свой отдельно.")
        }
    }

    /// The editor holds a text of the user, not only the version from the disk.
    private var own: Bool { !editor.writer.clean || editor.writer.stored }

    // MARK: Path and state

    private var state: (text: String, symbol: String, warns: Bool)? {
        if editor.writer.saving { return ("Сохранение…", "pencil", false) }
        if editor.writer.stuck { return ("Черновик не записан", "exclamationmark.triangle", true) }
        if editor.writer.unsaved != nil, !doc.conflict { return ("Файл не сохранён", "exclamationmark.triangle", true) }
        switch editor.writer.keeping {
        case .writing: return ("Запись черновика…", "pencil", false)
        case .restored: return ("Черновик восстановлен", "pencil", false)
        case .written: return ("Черновик записан", "pencil", false)
        default: return doc.conflict ? nil : ("Сохранено", "checkmark", false)
        }
    }

    private var bar: some View {
        let folder = doc.id.folder.isEmpty ? "" : doc.id.folder.replacingOccurrences(of: "/", with: " › ") + " › "
        return HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: editor.writer.header?.displayTitle ?? TextsKt.fileTitle(name: doc.id.name)).font(.headline)
                    .lineLimit(1).textSelection(.enabled).accessibilityAddTraits(.isHeader)
                Text(verbatim: folder + doc.id.name).foregroundStyle(.secondary)
                    .lineLimit(1).truncationMode(.head).textSelection(.enabled).help(doc.id.path)
                    .accessibilityLabel(doc.id.path)
            }
            Spacer(minLength: 0)
            if let state {
                Label(state.text, systemImage: state.symbol).fixedSize()
                    .foregroundStyle(state.warns ? AnyShapeStyle(Color.warning) : AnyShapeStyle(.secondary))
            }
        }
        .font(.callout).padding(.horizontal, 24).padding(.vertical, 9)
    }

    // MARK: Properties

    /// The order of the file is not known here, so the familiar names go first.
    private var fields: [(key: String, value: String)] {
        let known = ["type", "title", "project", "status", "priority", "tags"]
        return (editor.writer.header?.properties ?? [:]).map { ($0.key, $0.value.words) }.sorted {
            let a = known.firstIndex(of: $0.0) ?? known.count, b = known.firstIndex(of: $1.0) ?? known.count
            return a == b ? $0.0 < $1.0 : a < b
        }
    }

    @ViewBuilder private var properties: some View {
        let fields = fields
        if doc.source {
            strip {
                Text("Файл целиком, вместе со свойствами").foregroundStyle(.secondary)
                Spacer(minLength: 0)
                yaml("Скрыть свойства")
            }
        } else if editor.writer.header?.invalidHeader == true {
            strip {
                Label("Свойства не распознаны", systemImage: "exclamationmark.triangle").foregroundStyle(Color.warning)
                Spacer(minLength: 0)
                yaml("Открыть файл целиком")
            }
        } else if !fields.isEmpty || assignable != nil {
            strip {
                if !fields.isEmpty { Button { unfolded.toggle() } label: {
                    HStack(spacing: 6) {
                        Image(systemName: unfolded ? "chevron.down" : "chevron.right").font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary).frame(width: 10)
                        Text("Свойства").fontWeight(.medium)
                        Text("\(fields.count)").foregroundStyle(.secondary)
                    }.contentShape(Rectangle())
                }
                .buttonStyle(.plain).accessibilityLabel("Свойства, \(fields.count)")
                .accessibilityValue(unfolded ? "Показаны" : "Скрыты") }
                Spacer(minLength: 0)
                if let assignable { project(assignable) }
                if unfolded { yaml("Править свойства") }
            } below: {
                if unfolded {
                    if fields.count > 7 { ScrollView { table(fields) }.frame(height: 160) } else { table(fields) }
                }
            }
        }
    }

    /// A saved note may change its project here. The text of the file is not touched.
    private var assignable: KnowledgeNote? {
        doc.conflict ? nil : editor.projects.assignable(doc.version?.noteId)
    }

    private func project(_ note: KnowledgeNote) -> some View {
        let known = editor.projects.receivers, current = note.project.map(Exact.init)
        let missing = current.map { !known.contains($0) } ?? true
        let titles = known.map(\.text) + (missing ? [note.project ?? "Без проекта"] : []) + ["Новый проект…"]
        return HStack(spacing: 8) {
            Text("Проект").foregroundStyle(.secondary).accessibilityHidden(true)
            PopUp(label: "Проект", titles: titles, selected: current.flatMap(known.firstIndex) ?? known.count) {
                if known.indices.contains($0) { editor.projects.assign(note.version.noteId, to: known[$0]) }
                else if $0 == titles.count - 1 { editor.forms.propose(.project, assign: note.version.noteId) }
            }
        }
        .controlSize(.small).disabled(!editor.session.settledNote)
        .help(editor.session.settledNote ? note.assignHint : "Доступно без несохранённых правок")
    }

    private func yaml(_ title: String) -> some View {
        Button(title, action: editor.notes.toggleSource).controlSize(.small).fixedSize().disabled(!editor.session.settledNote)
            .help(editor.session.settledNote ? "" : "Доступно без несохранённых правок")
    }

    private func table(_ fields: [(key: String, value: String)]) -> some View {
        Grid(alignment: .topLeading, horizontalSpacing: 14, verticalSpacing: 5) {
            ForEach(fields, id: \.key) { field in
                GridRow {
                    Text(verbatim: field.key).foregroundStyle(.secondary).lineLimit(1)
                    Text(verbatim: field.value).lineLimit(3).textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }.accessibilityElement(children: .combine)
            }
        }
        .font(.callout).padding(.leading, 16)
    }

    private func strip(@ViewBuilder _ content: () -> some View, @ViewBuilder below: () -> some View = { EmptyView() }) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 12) { content() }.font(.callout).frame(minHeight: 20)
                below()
            }.padding(.horizontal, 24).padding(.vertical, 7)
            Divider()
        }
    }

    // MARK: Trouble

    private var copy: some View { Button("Скопировать текст", action: editor.notes.copyText) }

    /// Stays above the text and never covers it.
    @ViewBuilder private var notice: some View {
        let session = editor.notes.opened
        Group {
            if editor.writer.stuck {
                Notice(title: "Ошибка записи черновика", text: say("Не закрывайте редактор: последний текст есть только здесь. Выберите, что с ним сделать.")) {
                    Button("Повторить запись черновика", action: editor.notes.retryDraft).buttonStyle(.borderedProminent)
                    copy
                    if editor.session.working { Button("Сохранить мой текст отдельно") { editor.notes.settle(keepMine: true, session: session) } }
                    Button("Закрыть без записи…") { loss = .draft }
                }
            } else if doc.conflict {
                Notice(title: doc.missing ? "Файл удалён с диска" : "Файл изменён на диске", text: say(
                    own ? "Ваш текст остаётся в редакторе. Можно сохранить его " + (doc.missing ? "отдельной заметкой." : "рядом с исходным файлом.")
                        : doc.missing ? "Черновика нет. Запись о заметке можно убрать из хранилища."
                        : "В редакторе версия с диска. Примите её, чтобы продолжить работу.")) {
                    if own {
                        Button("Сохранить мой текст отдельно") { editor.notes.settle(keepMine: true, session: session) }
                            .buttonStyle(.borderedProminent)
                        Button(doc.missing ? "Удалить черновик и запись…" : "Взять версию с диска…") { loss = .disk }
                    } else if doc.missing {
                        Button("Убрать запись…") { loss = .disk }.buttonStyle(.borderedProminent)
                    } else {
                        Button("Принять версию с диска") { editor.notes.settle(keepMine: false, session: session) }
                            .buttonStyle(.borderedProminent)
                    }
                }
            } else if let reason = editor.writer.unsaved {
                Notice(title: "Файл не сохранён", text: reason) {
                    Button("Повторить сохранение", action: editor.notes.save).buttonStyle(.borderedProminent).disabled(!editor.writer.canSave)
                    copy
                }
            }
        }
        .disabled(editor.busy).frame(maxWidth: PlainText.Field.width).padding(.horizontal, 24).padding(.top, 14)
    }

    /// The last attempt to settle the trouble may have failed too.
    private func say(_ text: String) -> String { editor.writer.unsaved.map { text + "\n" + $0 } ?? text }
}

/// The size of the text in the editor. YAML is two points smaller.
enum TextSize {
    static let normal = 15.0
    static let range = 12.0...24.0
    static func larger(_ size: Double) -> Double { min(size + 1, range.upperBound) }

    /// Plus shares its key with the equals sign, and people press it without Shift.
    static func follow(_ event: NSEvent) -> NSEvent? {
        guard event.charactersIgnoringModifiers == "=",
              event.modifierFlags.intersection([.command, .shift, .option, .control]) == .command else { return event }
        let known = UserDefaults.standard.object(forKey: "textSize") as? Double ?? normal
        UserDefaults.standard.set(larger(known), forKey: "textSize")
        return nil
    }
}

/// Buttons in a row that continues on the next line.
struct Flow: Layout {
    var spacing = 8.0

    private func places(_ width: Double, _ views: Subviews) -> (size: CGSize, points: [CGPoint]) {
        var points = [CGPoint](), x = 0.0, y = 0.0, height = 0.0, right = 0.0
        for view in views {
            let size = view.sizeThatFits(.unspecified)
            if x > 0, x + size.width > width { (x, y, height) = (0, y + height + spacing, 0) }
            points.append(CGPoint(x: x, y: y))
            right = max(right, x + size.width)
            height = max(height, size.height)
            x += size.width + spacing
        }
        return (CGSize(width: right, height: y + height), points)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        places(proposal.width ?? .infinity, subviews).size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (view, point) in zip(subviews, places(bounds.width, subviews).points) {
            view.place(at: CGPoint(x: bounds.minX + point.x, y: bounds.minY + point.y), proposal: .unspecified)
        }
    }
}
