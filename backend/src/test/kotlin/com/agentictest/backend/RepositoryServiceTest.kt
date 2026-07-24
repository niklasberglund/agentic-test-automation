package com.agentictest.backend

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
