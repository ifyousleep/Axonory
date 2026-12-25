package com.ifyou.axonory.ui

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
        assertEquals(BackTarget.Folder("Лес/Кедр"), backTarget(Section.FILES, true, "Лес/Кедр", true))
        assertEquals(BackTarget.Folder("Лес"), backTarget(Section.FILES, true, "Лес/Кедр", false))
        assertEquals(BackTarget.Folder(""), backTarget(Section.FILES, true, "Лес", false))
        assertEquals(BackTarget.Inbox, backTarget(Section.FILES, true, "", false))
    }

    @Test fun demoDoesNotRouteToManagedInbox() {
        assertEquals(BackTarget.Folder(""), backTarget(Section.FILES, false, "", true))
        assertEquals(BackTarget.Exit, backTarget(Section.FILES, false, "", false))
    }
}
