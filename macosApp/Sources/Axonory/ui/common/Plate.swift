import SwiftUI
import VaultCore

/// A project by its first letter. The name always stands next to it, so VoiceOver passes the plate.
struct ProjectPlate: View {
    let name: String
    var size = 20.0

    var body: some View {
        let tint = ProjectTint.all[Int(ViewsKt.projectShade(project: name, count: Int32(ProjectTint.all.count)))]
        Text(verbatim: name.first { $0.isLetter || $0.isNumber }.map { String($0).uppercased() } ?? "#")
            .font(.system(size: size * 0.52, weight: .semibold)).foregroundStyle(tint.letter.color)
            .frame(width: size, height: size)
            .background(tint.soft.color, in: RoundedRectangle(cornerRadius: size * 0.3))
            .accessibilityHidden(true)
    }
}

#Preview("Project Plates") {
    HStack { ForEach(["Forest", "Garden", "Лес", "Сад"], id: \.self) { ProjectPlate(name: $0, size: 36) } }.padding(Space.l)
}
