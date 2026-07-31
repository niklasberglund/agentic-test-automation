package com.agentictest.backend

import com.agentictest.backend.repo.NotFoundException
import com.agentictest.model.BoundingBox
import com.agentictest.crawler.ElementIdentity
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RepositoryServiceTest {

    private fun manifest(fp: String, slug: String = "screen", vararg extra: String) = SnapshotManifest(
        fingerprint = fp,
        suggestedSlug = slug,
        elements = listOf(element("user field", "user"), element("login btn", "btn")) +
            extra.map { element("$it field", it) },
    )

    /**
     * Identity keys are what the dedup branch reconciles on, so a manifest built by hand
     * has to carry them or it exercises the "not reconcilable" refusal instead of the
     * behaviour under test. The shape matches what `ElementIdentity` emits.
     */
    private fun element(description: String, resourceId: String) = SnapshotElement(
        description = description,
        kind = ElementKind.INPUT,
        boundingBox = null,
        locators = listOf(CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, resourceId, 0)),
        identityKey = "${ElementIdentity.FORMAT}id:$resourceId#0",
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
     * The invariant the web UI's "ignore" feature rests on: curation must survive the next
     * capture of the same screen.
     *
     * This is the sharp edge of additive ingest. The dedup branch *does* write elements
     * now, and the thing it must never do is treat an ignored element as missing and add
     * it back as a fresh ACTIVE row — the operator would ignore it, capture again, and
     * watch it return. Matching is on identity key, which an archived row still has.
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
     * The point of the whole feature: a screen captured twice is the *union* of what the
     * two captures saw, so anything below the fold the first time can be reached by
     * capturing again further down.
     */
    @Test
    fun `a re-capture adds the elements it revealed and leaves the rest alone`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)
        val before = rig.repo.listElements(view.viewId).associateBy { it.id }

        val again = rig.repo.ingestSnapshot(version.id, manifest("fp-1", "screen", "promo", "footer"), null, null)

        assertFalse(again.created)
        assertEquals(2, again.elementsAdded)
        assertEquals(4, rig.repo.listElements(view.viewId).size)
        // The originals are the same rows, not replacements: same ids, same slugs.
        val after = rig.repo.listElements(view.viewId).associateBy { it.id }
        before.forEach { (id, element) ->
            assertEquals(element.slug, after[id]?.slug, "an element already stored must not be rewritten")
        }
    }

    /** Capturing the same screen twice is the ordinary case and must stay a no-op. */
    @Test
    fun `a re-capture that reveals nothing adds nothing`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        val again = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        assertEquals(0, again.elementsAdded)
        assertEquals(2, rig.repo.listElements(view.viewId).size)
    }

    /**
     * An element identifiable only by absolute XPath cannot be told apart from one already
     * stored — the XPath encodes a sibling index valid only at the scroll offset it was
     * captured at. Adding it would risk a duplicate, which silently splits a plan's
     * grounding, so ingest refuses. A missing element is the cheaper mistake.
     */
    @Test
    fun `a re-capture skips elements with no stable identity`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        val anonymous = SnapshotElement(
            description = "a row with nothing but an xpath",
            kind = ElementKind.TEXT,
            boundingBox = null,
            locators = listOf(CreateLocatorRequest(LocatorStrategy.XPATH, "/hierarchy/x[3]", 99)),
            identityKey = "",
        )
        val withAnonymous = manifest("fp-1").let { it.copy(elements = it.elements + anonymous) }
        val again = rig.repo.ingestSnapshot(version.id, withAnonymous, null, null)

        assertEquals(0, again.elementsAdded)
        assertEquals(2, rig.repo.listElements(view.viewId).size)
    }

    /**
     * Pre-V4 rows have no identity, so every element of a re-capture would look new and the
     * view would double. Such a view stays on the old blobs-only path until it is deleted
     * and captured fresh.
     */
    @Test
    fun `a view captured before identity keys is left on the blobs-only path`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)
        rig.clearIdentityKeys(view.viewId)

        val again = rig.repo.ingestSnapshot(version.id, manifest("fp-1", "screen", "promo"), "shot2", "src2")

        assertEquals(0, again.elementsAdded)
        assertEquals(2, rig.repo.listElements(view.viewId).size, "a legacy view must not double")
        assertEquals("shot2", rig.repo.getView(view.viewId).screenshotBlob, "blobs still refresh")
    }

    /**
     * Changing how an identity key is derived is a breaking change for every view already
     * captured: none of the stored keys can match what a capture produces now, so without
     * the format stamp every element would look new and the view would silently double.
     */
    @Test
    fun `a view captured under an older key format is left on the blobs-only path`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)
        rig.stampOldFormatIdentityKeys(view.viewId)

        val again = rig.repo.ingestSnapshot(version.id, manifest("fp-1", "screen", "promo"), "shot2", "src2")

        assertEquals(0, again.elementsAdded)
        assertEquals(2, rig.repo.listElements(view.viewId).size, "an old-format view must not double")
        assertEquals("shot2", rig.repo.getView(view.viewId).screenshotBlob, "blobs still refresh")
    }

    /**
     * A slug added by a re-capture has to be unique against what is already stored, not
     * just against the rest of this manifest — it is half of the `view.element` ref a plan
     * targets, and the DB has a unique index on (view_id, slug).
     */
    @Test
    fun `an added element cannot take a slug an existing one holds`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        // "element_1" is what the first capture's first element already took.
        val collides = element("a newly revealed row", "promo").copy(slug = "element_1")
        val withCollision = manifest("fp-1").let { it.copy(elements = it.elements + collides) }
        rig.repo.ingestSnapshot(version.id, withCollision, null, null)

        val slugs = rig.repo.listElements(view.viewId).map { it.slug }
        assertEquals(slugs.size, slugs.toSet().size, "slugs must stay unique within the view")
        assertTrue(slugs.contains("element_1_2"))
    }

    /**
     * A scrolling capture routes later frames by view id, not fingerprint — scrolling
     * changes the fingerprint as soon as the hierarchy's shape does, and routing on it
     * would scatter one screen across several views.
     */
    @Test
    fun `merging a frame into a named view adds what is new`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        // A scrolled frame: one element in common, one revealed. Its fingerprint is
        // irrelevant here, which is the whole point of the entry point.
        val frame = listOf(element("login btn", "btn"), element("promo field", "promo"))
        val added = rig.repo.mergeIntoView(view.viewId, frame)

        assertEquals(1, added)
        assertEquals(3, rig.repo.listElements(view.viewId).size)
    }

    /**
     * The guard that keeps the scrolling capture from fusing two screens into one view: a
     * frame with nothing in common is not this screen scrolled, it is somewhere else.
     */
    @Test
    fun `merging a frame that shares nothing is refused`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(version.id, manifest("fp-1"), null, null)

        val elsewhere = listOf(element("greeting", "greeting"), element("avatar", "avatar"))
        val added = rig.repo.mergeIntoView(view.viewId, elsewhere)

        assertNull(added, "no overlap must be refused, not merged")
        assertEquals(2, rig.repo.listElements(view.viewId).size, "and must write nothing")
    }

    /**
     * The view keeps the *first* frame's screenshot, so a later frame's coordinates would
     * place an element's box against a picture it was never measured in.
     */
    @Test
    fun `merging a frame does not move the bounds of elements already stored`() {
        val rig = TestRig()
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val seed = manifest("fp-1").let {
            it.copy(elements = it.elements.map { el -> el.copy(boundingBox = BoundingBox(0, 500, 100, 40)) })
        }
        val view = rig.repo.ingestSnapshot(version.id, seed, null, null)

        // The same element, seen again 300px higher after a scroll.
        val scrolled = listOf(element("login btn", "btn").copy(boundingBox = BoundingBox(0, 200, 100, 40)))
        rig.repo.mergeIntoView(view.viewId, scrolled)

        val stored = rig.repo.listElements(view.viewId).first { it.slug == "element_2" }
        assertEquals(BoundingBox(0, 500, 100, 40), stored.boundingBox)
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
