import SwiftUI
import VaultCore

/// A project by its first letter. The name always stands next to it, so VoiceOver passes the plate.
struct ProjectPlate: View {
    let name: String
    var size = 20.0

    var body: some View {
        let tint = ProjectTint.of(ProjectShadeKt.projectShade(project: name))
        Text(verbatim: ProjectShadeKt.projectInitial(project: name))
            .font(.system(size: size * 0.52, weight: .semibold)).foregroundStyle(tint.letterColor)
            .frame(width: size, height: size)
            .background(tint.softColor, in: RoundedRectangle(cornerRadius: size * 0.3))
            .accessibilityHidden(true)
    }
}

#Preview("Project Plates") {
    HStack { ForEach(["Forest", "Garden", "Лес", "Сад"], id: \.self) { ProjectPlate(name: $0, size: 36) } }.padding(Space.l)
}
