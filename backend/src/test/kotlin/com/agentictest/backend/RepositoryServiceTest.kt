package com.agentictest.backend

import com.agentictest.backend.repo.NotFoundException
import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.ElementKind
import com.agentictest.model.ElementStatus
import com.agentictest.model.LocatorStrategy
import com.agentictest.model.SnapshotElement
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.UpdateElementRequest
import com.agentictest.model.ViewStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RepositoryServiceTest {

    private fun manifest(fp: String, slug: String = "screen") = SnapshotManifest(
        fingerprint = fp,
        suggestedSlug = slug,
        elements = listOf(
            SnapshotElement("user field", ElementKind.INPUT, null, listOf(CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, "user", 0))),
            SnapshotElement("login btn", ElementKind.BUTTON, null, listOf(CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, "btn", 0))),
        ),
    )

    @Test
    fun `snapshot ingest dedups by fingerprint`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")

        val first = rig.repo.ingestSnapshot(version.id, manifest("fp-abc"), "shot1", "src1")
        val second = rig.repo.ingestSnapshot(version.id, manifest("fp-abc"), "shot2", "src2")

        assertTrue(first.created)
        assertFalse(second.created, "second snapshot with same fingerprint must dedup")
        assertEquals(first.viewId, second.viewId)
        assertEquals(1, rig.repo.listViews(version.id).size)
        assertEquals(2, rig.repo.listElements(first.viewId).size)
    }

    @Test
    fun `repo fingerprint changes when an element description is edited`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        val before = rig.repo.repoFingerprint(version.id)
        val anElement = rig.repo.listElements(view.viewId).first()
        rig.repo.updateElement(anElement.id, UpdateElementRequest(description = "a totally different description"))
        val after = rig.repo.repoFingerprint(version.id)

        assertNotEquals(before, after)
    }

    /**
     * The invariant the web UI's "ignore" feature rests on: curation must survive the
     * next capture of the same screen. It holds because `ingestSnapshot`'s dedup branch
     * only refreshes the blobs — if that branch ever grows an element-refresh step,
     * ignored elements would silently come back and this test is what catches it.
     */
    @Test
    fun `archiving survives a re-capture of the same view`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        val ignored = rig.repo.listElements(view.viewId).first()
        rig.repo.archiveElement(ignored.id)

        val again = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), "shot2", "src2")

        assertFalse(again.created, "same fingerprint must dedup, not create a second view")
        assertEquals(view.viewId, again.viewId)
        assertEquals(ElementStatus.ARCHIVED, rig.repo.getElement(ignored.id).status)
        assertEquals(1, rig.repo.listElements(view.viewId).size, "the ignored element must stay ignored")
        assertEquals(2, rig.repo.listElements(view.viewId, includeArchived = true).size, "and must not be duplicated")
    }

    /**
     * Deleting must take the elements with it — an orphaned element row would still be
     * reachable by id and would keep counting toward nothing.
     */
    @Test
    fun `deleting a view removes its elements`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)
        val elementIds = rig.repo.listElements(view.viewId).map { it.id }

        rig.repo.deleteView(view.viewId)

        assertTrue(rig.repo.listViews(version.id, includeArchived = true).isEmpty())
        assertThrows(NotFoundException::class.java) { rig.repo.getView(view.viewId) }
        elementIds.forEach { id ->
            assertThrows(NotFoundException::class.java) { rig.repo.getElement(id) }
        }
    }

    /**
     * The reason delete exists alongside archive: dedup ignores status, so an archived
     * view still swallows a re-capture of that screen. Deleting frees the fingerprint.
     */
    @Test
    fun `deleting a view frees its fingerprint for a fresh capture`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val first = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        rig.repo.archiveView(first.viewId)
        val whileArchived = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)
        assertFalse(whileArchived.created, "an archived view still absorbs the re-capture")
        assertEquals(first.viewId, whileArchived.viewId)

        rig.repo.deleteView(first.viewId)
        val afterDelete = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        assertTrue(afterDelete.created, "the fingerprint must be free once the view is gone")
        assertNotEquals(first.viewId, afterDelete.viewId)
    }

    @Test
    fun `repo fingerprint changes when an element is archived`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        val before = rig.repo.repoFingerprint(version.id)
        val ignored = rig.repo.listElements(view.viewId).first()
        rig.repo.archiveElement(ignored.id)
        val after = rig.repo.repoFingerprint(version.id)

        // A changed fingerprint is what busts the plan cache, so ignoring an element
        // forces the next resolve to re-plan against the reduced repo.
        assertNotEquals(before, after)

        // ...and restoring it puts the repo back exactly where it was.
        rig.repo.updateElement(ignored.id, UpdateElementRequest(status = ElementStatus.ACTIVE))
        assertEquals(before, rig.repo.repoFingerprint(version.id))
    }

    @Test
    fun `archived elements drop out of the curated repo`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        val elementsBefore = rig.repo.activeRepo(version.id).flatMap { it.elements }.size
        val anElement = rig.repo.listElements(view.viewId).first()
        rig.repo.archiveElement(anElement.id)
        val elementsAfter = rig.repo.activeRepo(version.id).flatMap { it.elements }.size

        assertEquals(elementsBefore - 1, elementsAfter)
    }

    @Test
    fun `archived elements drop out of listings and the element count`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        val archived = rig.repo.listElements(view.viewId).first()
        rig.repo.archiveElement(archived.id)

        // The listing the web UI reads must agree with what the planner can ground against.
        val listed = rig.repo.listElements(view.viewId)
        assertEquals(1, listed.size)
        assertFalse(listed.any { it.id == archived.id }, "archived element must not be listed")
        assertEquals(1, rig.repo.listViews(version.id).single().elementCount)

        // ...but stays reachable, both by id and via the escape hatch.
        assertEquals(2, rig.repo.listElements(view.viewId, includeArchived = true).size)
        assertEquals(ElementStatus.ARCHIVED, rig.repo.getElement(archived.id).status)
    }

    @Test
    fun `archived views drop out of the listing but remain fetchable by id`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        // Distinct slugs: view slugs are unique per version because plan refs are `view.element`.
        val kept = rig.repo.ingestSnapshot(version.id, manifest("fp-keep", "login"), null, null)
        val gone = rig.repo.ingestSnapshot(version.id, manifest("fp-gone", "products"), null, null)

        rig.repo.archiveView(gone.viewId)

        assertEquals(listOf(kept.viewId), rig.repo.listViews(version.id).map { it.id })
        assertEquals(2, rig.repo.listViews(version.id, includeArchived = true).size)
        assertEquals(ViewStatus.ARCHIVED, rig.repo.getView(gone.viewId).status)
    }
}
