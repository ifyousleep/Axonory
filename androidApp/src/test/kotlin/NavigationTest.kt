package com.ifyou.axonory

import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationTest {
    @Test fun inboxIsRootEvenWhenNotesRemembersNestedFolder() {
        assertEquals(BackTarget.Exit, backTarget(Section.INBOX, true, "Лес/Кедр", false))
    }

    @Test fun projectsReturnToInboxRegardlessOfNotesPath() {
        assertEquals(BackTarget.Inbox, backTarget(Section.PROJECTS, true, "Лес", false))
    }

    @Test fun editorReturnsToSameFolderBeforeAscending() {
        assertEquals(BackTarget.Folder("Лес/Кедр"), backTarget(Section.NOTES, true, "Лес/Кедр", true))
        assertEquals(BackTarget.Folder("Лес"), backTarget(Section.NOTES, true, "Лес/Кедр", false))
        assertEquals(BackTarget.Folder(""), backTarget(Section.NOTES, true, "Лес", false))
        assertEquals(BackTarget.Inbox, backTarget(Section.NOTES, true, "", false))
    }

    @Test fun demoDoesNotRouteToManagedInbox() {
        assertEquals(BackTarget.Folder(""), backTarget(Section.NOTES, false, "", true))
        assertEquals(BackTarget.Exit, backTarget(Section.NOTES, false, "", false))
    }
}
