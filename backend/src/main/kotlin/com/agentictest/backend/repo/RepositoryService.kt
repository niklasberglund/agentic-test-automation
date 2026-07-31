package com.agentictest.backend.repo

import com.agentictest.backend.db.AppVersions
import com.agentictest.backend.db.Apps
import com.agentictest.backend.db.Elements
import com.agentictest.backend.db.Locators
import com.agentictest.backend.db.Views
import com.agentictest.crawler.ElementIdentity
import com.agentictest.model.AppDto
import com.agentictest.model.AppVersionDto
import com.agentictest.model.BoundingBox
import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.ElementDto
import com.agentictest.model.ElementKind
import com.agentictest.model.ElementStatus
import com.agentictest.model.LocatorDto
import com.agentictest.model.LocatorStrategy
import com.agentictest.model.SnapshotElement
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.SnapshotResult
import com.agentictest.model.UpdateElementRequest
import com.agentictest.model.UpdateLocatorRequest
import com.agentictest.model.UpdateViewRequest
import com.agentictest.model.ViewDto
import com.agentictest.model.ViewSource
import com.agentictest.model.ViewStatus
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.UUID

/** Thrown for client-recoverable failures; mapped to 4xx by the API layer. */
class NotFoundException(message: String) : RuntimeException(message)

class RepositoryService(private val db: Database) {

    private val log = org.slf4j.LoggerFactory.getLogger(javaClass)

    // ---- Apps ---------------------------------------------------------------

    fun listApps(): List<AppDto> = tx {
        Apps.selectAll().map { it.toAppDto() }
    }

    fun createApp(name: String, platform: String): AppDto = tx {
        val existing = Apps.selectAll().where { Apps.name eq name }.firstOrNull()
        if (existing != null) return@tx existing.toAppDto()
        val id = newId("app")
        Apps.insert {
            it[Apps.id] = id
            it[Apps.name] = name
            it[Apps.platform] = platform
            it[createdAt] = now()
        }
        AppDto(id, name, platform)
    }

    fun getApp(id: String): AppDto = tx {
        Apps.selectAll().where { Apps.id eq id }.firstOrNull()?.toAppDto()
            ?: throw NotFoundException("app $id not found")
    }

    fun findAppByName(name: String): AppDto? = tx {
        Apps.selectAll().where { Apps.name eq name }.firstOrNull()?.toAppDto()
    }

    // ---- App versions -------------------------------------------------------

    fun listVersions(appId: String): List<AppVersionDto> = tx {
        AppVersions.selectAll().where { AppVersions.appId eq appId }.map { it.toVersionDto() }
    }

    fun createVersion(appId: String, label: String): AppVersionDto = tx {
        getAppOrThrow(appId)
        val existing = AppVersions.selectAll()
            .where { (AppVersions.appId eq appId) and (AppVersions.label eq label) }
            .firstOrNull()
        if (existing != null) return@tx existing.toVersionDto()
        val id = newId("av")
        AppVersions.insert {
            it[AppVersions.id] = id
            it[AppVersions.appId] = appId
            it[AppVersions.label] = label
            it[createdAt] = now()
        }
        AppVersionDto(id, appId, label)
    }

    fun getVersion(id: String): AppVersionDto = tx {
        AppVersions.selectAll().where { AppVersions.id eq id }.firstOrNull()?.toVersionDto()
            ?: throw NotFoundException("app version $id not found")
    }

    fun findVersion(appId: String, label: String): AppVersionDto? = tx {
        AppVersions.selectAll()
            .where { (AppVersions.appId eq appId) and (AppVersions.label eq label) }
            .firstOrNull()?.toVersionDto()
    }

    // ---- Views --------------------------------------------------------------

    /**
     * ACTIVE views only unless [includeArchived]. The planner grounds against ACTIVE content
     * ([activeRepo]), so an unfiltered listing would show elements no plan can target.
     */
    fun listViews(appVersionId: String, includeArchived: Boolean = false): List<ViewDto> = tx {
        Views.selectAll()
            .where {
                (Views.appVersionId eq appVersionId).let { base ->
                    if (includeArchived) base else base and (Views.status eq ViewStatus.ACTIVE.name)
                }
            }
            .map { it.toViewDto(elementCount = countElements(it[Views.id], includeArchived)) }
    }

    /** Fetched by id, so an archived view is still readable — only *listings* filter. */
    fun getView(id: String): ViewDto = tx {
        Views.selectAll().where { Views.id eq id }.firstOrNull()
            ?.toViewDto(elementCount = countElements(id))
            ?: throw NotFoundException("view $id not found")
    }

    fun updateView(id: String, req: UpdateViewRequest): ViewDto = tx {
        Views.selectAll().where { Views.id eq id }.firstOrNull()
            ?: throw NotFoundException("view $id not found")
        Views.update({ Views.id eq id }) { row ->
            req.slug?.let { row[slug] = it }
            req.description?.let { row[description] = it }
            req.status?.let { row[status] = it.name }
        }
        getView(id)
    }

    fun archiveView(id: String): ViewDto =
        updateView(id, UpdateViewRequest(status = ViewStatus.ARCHIVED))

    /**
     * Removes the view outright, with its elements and their locators.
     *
     * The reason this exists alongside [archiveView]: `ingestSnapshot` dedups on
     * (appVersion, fingerprint) regardless of status, so an *archived* view still absorbs
     * a re-capture of that screen — the operator captures it again and it disappears into
     * the hidden row. Deleting frees the fingerprint, which is what someone who captured
     * the wrong screen actually wants.
     *
     * Blobs are deliberately left alone: [BlobStore] is content-addressed, so the same
     * screenshot bytes may back another view, and deleting by hash here could blank an
     * unrelated screen.
     */
    fun deleteView(id: String) = tx {
        Views.selectAll().where { Views.id eq id }.firstOrNull()
            ?: throw NotFoundException("view $id not found")
        // No FK cascade in the schema, so the children go first and by hand — orphaned
        // elements would otherwise linger and still be reachable by id.
        val elementIds = Elements.selectAll()
            .where { Elements.viewId eq id }
            .map { it[Elements.id] }
        if (elementIds.isNotEmpty()) {
            Locators.deleteWhere { Locators.elementId inList elementIds }
            Elements.deleteWhere { Elements.viewId eq id }
        }
        Views.deleteWhere { Views.id eq id }
        Unit
    }

    // ---- Elements -----------------------------------------------------------

    /** ACTIVE elements only unless [includeArchived] — see [listViews]. */
    fun listElements(viewId: String, includeArchived: Boolean = false): List<ElementDto> = tx {
        Elements.selectAll()
            .where {
                (Elements.viewId eq viewId).let { base ->
                    if (includeArchived) base else base and (Elements.status eq ElementStatus.ACTIVE.name)
                }
            }
            .map { it.toElementDto(loadLocators(it[Elements.id])) }
    }

    fun getElement(id: String): ElementDto = tx {
        Elements.selectAll().where { Elements.id eq id }.firstOrNull()
            ?.toElementDto(loadLocators(id))
            ?: throw NotFoundException("element $id not found")
    }

    fun updateElement(id: String, req: UpdateElementRequest): ElementDto = tx {
        Elements.selectAll().where { Elements.id eq id }.firstOrNull()
            ?: throw NotFoundException("element $id not found")
        Elements.update({ Elements.id eq id }) { row ->
            req.slug?.let { row[slug] = it }
            req.description?.let { row[description] = it }
            req.kind?.let { row[kind] = it.name }
            req.status?.let { row[status] = it.name }
        }
        getElement(id)
    }

    fun archiveElement(id: String): ElementDto =
        updateElement(id, UpdateElementRequest(status = ElementStatus.ARCHIVED))

    // ---- Locators -----------------------------------------------------------

    fun addLocator(elementId: String, req: CreateLocatorRequest): LocatorDto = tx {
        Elements.selectAll().where { Elements.id eq elementId }.firstOrNull()
            ?: throw NotFoundException("element $elementId not found")
        val id = newId("loc")
        Locators.insert {
            it[Locators.id] = id
            it[Locators.elementId] = elementId
            it[strategy] = req.strategy.name
            it[value] = req.value
            it[priority] = req.priority
            it[successCount] = 0
            it[failureCount] = 0
        }
        LocatorDto(id, req.strategy, req.value, req.priority)
    }

    fun updateLocator(id: String, req: UpdateLocatorRequest): LocatorDto = tx {
        val row = Locators.selectAll().where { Locators.id eq id }.firstOrNull()
            ?: throw NotFoundException("locator $id not found")
        Locators.update({ Locators.id eq id }) { r ->
            req.value?.let { r[value] = it }
            req.priority?.let { r[priority] = it }
        }
        Locators.selectAll().where { Locators.id eq id }.first().toLocatorDto()
    }

    fun deleteLocator(id: String) = tx {
        val deleted = Locators.deleteWhere { Locators.id eq id }
        if (deleted == 0) throw NotFoundException("locator $id not found")
    }

    // ---- Snapshot ingest ----------------------------------------------------

    /**
     * Ingest a crawler snapshot: dedup by (appVersion, fingerprint). If the view already
     * exists, its blobs are refreshed and any element this capture revealed for the first
     * time is added ([reconcileElements]); its curated slug/description and every element
     * already stored are left exactly as they are — the crawler must not clobber manual
     * naming. New views arrive unnamed.
     */
    fun ingestSnapshot(
        appVersionId: String,
        manifest: SnapshotManifest,
        screenshotBlob: String?,
        pageSourceBlob: String?,
    ): SnapshotResult = tx {
        getVersionRowOrThrow(appVersionId)
        val existing = Views.selectAll()
            .where { (Views.appVersionId eq appVersionId) and (Views.fingerprint eq manifest.fingerprint) }
            .firstOrNull()

        if (existing != null) {
            val viewId = existing[Views.id]
            // Guarded: with neither blob present there is nothing to set, and Exposed
            // rejects an UPDATE with no assignments rather than making it a no-op.
            if (screenshotBlob != null || pageSourceBlob != null) {
                Views.update({ Views.id eq viewId }) { row ->
                    screenshotBlob?.let { row[Views.screenshotBlob] = it }
                    pageSourceBlob?.let { row[Views.pageSourceBlob] = it }
                }
            }
            return@tx SnapshotResult(
                viewId = viewId,
                created = false,
                fingerprint = manifest.fingerprint,
                elementsAdded = reconcileElements(viewId, manifest.elements),
            )
        }

        val viewId = newId("view")
        Views.insert { row ->
            row[Views.id] = viewId
            row[Views.appVersionId] = appVersionId
            row[slug] = manifest.suggestedSlug
            row[description] = manifest.viewDescription
            row[fingerprint] = manifest.fingerprint
            row[viewSource] = ViewSource.CRAWLER.name
            row[status] = ViewStatus.ACTIVE.name
            row[Views.screenshotBlob] = screenshotBlob
            row[Views.pageSourceBlob] = pageSourceBlob
            row[createdAt] = now()
        }
        val takenSlugs = mutableSetOf<String>()
        manifest.elements.forEachIndexed { idx, el -> insertElement(viewId, el, idx, takenSlugs) }
        SnapshotResult(
            viewId = viewId,
            created = true,
            fingerprint = manifest.fingerprint,
            elementsAdded = manifest.elements.size,
        )
    }

    /**
     * Merge a frame into a view **named explicitly**, bypassing the fingerprint dedup that
     * [ingestSnapshot] routes on. Returns how many elements it added, or null if the frame
     * shares no element with the view.
     *
     * This exists for the scrolling capture, and only for it. Scrolling changes a view's
     * fingerprint whenever the hierarchy's *shape* changes — a `RecyclerView` recycling
     * rows, a section header coming into range — so routing later frames by fingerprint
     * would scatter one screen across several views, which is the exact problem the
     * scrolling capture is there to solve. The operator pressing the button is the
     * assertion that these frames are one screen; the view id carries that assertion.
     *
     * The null return is the guard on that assertion. A frame with **no identity key in
     * common** with what is stored is not a scrolled view of the same screen — the swipe
     * navigated somewhere. Merging it would silently fuse two screens into one view and
     * poison every plan grounded on it, so the caller is told to stop instead. An overlap
     * of even one element is enough: the alternative, requiring several, throws away the
     * legitimate case of a long list whose rows are nearly all replaced by one swipe.
     *
     * Bounds are **not** refreshed here, unlike a plain re-capture. The view keeps the
     * first frame's screenshot, so writing a later frame's coordinates onto an element
     * would place its box against a picture it was never measured in.
     */
    fun mergeIntoView(viewId: String, elements: List<SnapshotElement>): Int? = tx {
        Views.selectAll().where { Views.id eq viewId }.firstOrNull()
            ?: throw NotFoundException("view $viewId not found")
        val stored = storedIdentity(viewId) ?: return@tx 0
        val overlaps = elements.any { it.identityKey.isNotBlank() && it.identityKey in stored.idsByKey }
        if (!overlaps) return@tx null
        reconcileElements(viewId, elements, refreshBounds = false)
    }

    /**
     * The additive half of the dedup branch: elements this capture saw that the view does
     * not already have are inserted, everything else is left alone. Returns how many were
     * added.
     *
     * The rules here are what the whole thing rests on:
     *
     *  - **Matched elements are never rewritten**, beyond refreshing bounds to stay in
     *     step with the screenshot blob this capture just replaced — which is why
     *     [refreshBounds] is off for a caller that leaves the screenshot alone. Slug,
     *     description and
     *     status are curation, and a capture is not allowed to undo curation — an element
     *     the operator ignored must stay ignored rather than reappear as a fresh ACTIVE
     *     row, which is the failure mode a naive "insert what's missing" ships with.
     *  - **Nothing is ever deleted.** An element absent from this capture is off-screen or
     *     conditionally rendered, not gone; a view is the union of every capture of it.
     *  - **An element with no identity key is skipped**, not inserted. It has nothing but
     *     an absolute XPath to identify it, so it cannot be told apart from one already
     *     stored, and a duplicate would silently split the plan's grounding for that
     *     element. See `ElementIdentity`.
     *  - **A view whose rows all predate V4 is left alone entirely.** Their identity is
     *     null and unrecoverable, so every element would look new and the view would
     *     double in size on the next capture.
     */
    private fun reconcileElements(
        viewId: String,
        elements: List<SnapshotElement>,
        refreshBounds: Boolean = true,
    ): Int {
        val stored = storedIdentity(viewId) ?: return 0
        var added = 0
        elements.forEachIndexed { idx, el ->
            if (el.identityKey.isBlank()) return@forEachIndexed
            val existingId = stored.idsByKey[el.identityKey]
            if (existingId != null) {
                el.boundingBox?.takeIf { refreshBounds }?.let { box ->
                    Elements.update({ Elements.id eq existingId }) { row ->
                        row[bboxX] = box.x
                        row[bboxY] = box.y
                        row[bboxW] = box.width
                        row[bboxH] = box.height
                    }
                }
                return@forEachIndexed
            }
            insertElement(viewId, el, idx, stored.takenSlugs)
            added++
        }
        if (added > 0) log.info("re-capture of view {} added {} newly-revealed element(s)", viewId, added)
        return added
    }

    /**
     * Null for a view this process cannot reconcile — see [reconcileElements].
     *
     * Two ways that happens, and they are the same problem: the view's elements were
     * written before identity keys existed (null), or under an **older derivation** of them
     * (`ElementIdentity.FORMAT`). Either way none of the stored keys can match what a
     * capture derives now, so every element would look new and the view would double in
     * size. Changing how a key is derived is a breaking change for stored views, which is
     * why the format is stamped on the key rather than left implicit.
     */
    private fun storedIdentity(viewId: String): StoredIdentity? {
        val rows = Elements.selectAll()
            .where { Elements.viewId eq viewId }
            .map { StoredElement(it[Elements.id], it[Elements.slug], it[Elements.identityKey]) }
        if (rows.isNotEmpty() && rows.none { it.identityKey?.startsWith(ElementIdentity.FORMAT) == true }) {
            log.info(
                "view {} has no current-format element identity keys; re-capture refreshes " +
                    "blobs only — delete and re-capture it to opt in",
                viewId,
            )
            return null
        }
        return StoredIdentity(
            idsByKey = rows.mapNotNull { row -> row.identityKey?.let { it to row.id } }.toMap(),
            takenSlugs = rows.mapTo(mutableSetOf()) { it.slug },
        )
    }

    private class StoredElement(val id: String, val slug: String, val identityKey: String?)

    private class StoredIdentity(val idsByKey: Map<String, String>, val takenSlugs: MutableSet<String>)

    /**
     * Element slugs are half of the `view.element` ref a plan targets, so they have to be
     * unique within the view. A proposed name that collides gets a numeric suffix rather
     * than being dropped — two "continue" buttons on one screen is ordinary. [taken] is
     * seeded from the stored rows on the reconcile path, so an added element cannot take
     * a slug an existing one already holds.
     */
    private fun insertElement(viewId: String, el: SnapshotElement, index: Int, taken: MutableSet<String>) {
        val elementId = newId("el")
        Elements.insert { row ->
            row[Elements.id] = elementId
            row[Elements.viewId] = viewId
            row[slug] = uniqueSlug(el.slug.ifBlank { "element_${index + 1}" }, taken)
            row[description] = el.description
            row[kind] = el.kind.name
            row[bboxX] = el.boundingBox?.x
            row[bboxY] = el.boundingBox?.y
            row[bboxW] = el.boundingBox?.width
            row[bboxH] = el.boundingBox?.height
            row[status] = ElementStatus.ACTIVE.name
            row[createdAt] = now()
            row[identityKey] = el.identityKey.ifBlank { null }
        }
        el.locators.forEach { loc ->
            Locators.insert { row ->
                row[Locators.id] = newId("loc")
                row[Locators.elementId] = elementId
                row[strategy] = loc.strategy.name
                row[value] = loc.value
                row[priority] = loc.priority
                row[successCount] = 0
                row[failureCount] = 0
            }
        }
    }

    /**
     * Replace a view's screenshot without touching anything else.
     *
     * For the scrolling capture, which can only produce its picture — the stitched tall
     * screenshot — once every frame is in. Separate from [ingestSnapshot] because by then
     * the elements are long written, and separate from [updateView] because a screenshot is
     * not curation: nothing in the UI edits it.
     */
    fun setScreenshotBlob(viewId: String, blobHash: String) = tx {
        val updated = Views.update({ Views.id eq viewId }) { it[screenshotBlob] = blobHash }
        if (updated == 0) throw NotFoundException("view $viewId not found")
        Unit
    }

    /**
     * The fingerprint dedup check, exposed so callers can find out whether a snapshot is
     * new *before* paying for anything expensive on the way to [ingestSnapshot] — the
     * dedup branch would throw that work away.
     */
    fun findViewIdByFingerprint(appVersionId: String, fingerprint: String): String? = tx {
        Views.selectAll()
            .where { (Views.appVersionId eq appVersionId) and (Views.fingerprint eq fingerprint) }
            .firstOrNull()
            ?.get(Views.id)
    }

    /**
     * Which of [keys] this view has never seen — i.e. exactly the elements [ingestSnapshot]
     * would add. Exposed so the naming pass can be spent on those and only those, and
     * skipped altogether when a re-capture reveals nothing.
     *
     * It mirrors [reconcileElements]'s refusals deliberately: blank keys and pre-V4 views
     * come back empty, because naming an element ingest is going to drop is the same wasted
     * call the dedup branch has always existed to avoid.
     */
    fun unseenIdentityKeys(viewId: String, keys: List<String>): Set<String> = tx {
        val stored = storedIdentity(viewId) ?: return@tx emptySet()
        keys.filterTo(mutableSetOf()) { it.isNotBlank() && it !in stored.idsByKey }
    }

    private fun uniqueSlug(proposed: String, taken: MutableSet<String>): String {
        var candidate = proposed
        var suffix = 2
        while (!taken.add(candidate)) {
            candidate = "${proposed}_$suffix"
            suffix++
        }
        return candidate
    }

    // ---- Curated read model (fingerprint + planner grounding) ---------------

    fun activeRepo(appVersionId: String): List<RepoView> = tx {
        Views.selectAll()
            .where { (Views.appVersionId eq appVersionId) and (Views.status eq ViewStatus.ACTIVE.name) }
            .map { viewRow ->
                val viewId = viewRow[Views.id]
                val viewSlug = viewRow[Views.slug]
                val elements = Elements.selectAll()
                    .where { (Elements.viewId eq viewId) and (Elements.status eq ElementStatus.ACTIVE.name) }
                    .map { elRow ->
                        val elSlug = elRow[Elements.slug]
                        RepoElement(
                            ref = "$viewSlug.$elSlug",
                            slug = elSlug,
                            description = elRow[Elements.description],
                            kind = ElementKind.valueOf(elRow[Elements.kind]),
                            locators = loadLocators(elRow[Elements.id]),
                        )
                    }
                RepoView(
                    slug = viewSlug,
                    description = viewRow[Views.description],
                    elements = elements,
                )
            }
    }

    fun repoFingerprint(appVersionId: String): String =
        FingerprintService.fingerprint(activeRepo(appVersionId))

    // ---- helpers ------------------------------------------------------------

    private fun <T> tx(block: () -> T): T = transaction(db) { block() }

    private fun getAppOrThrow(id: String) =
        Apps.selectAll().where { Apps.id eq id }.firstOrNull()
            ?: throw NotFoundException("app $id not found")

    private fun getVersionRowOrThrow(id: String) =
        AppVersions.selectAll().where { AppVersions.id eq id }.firstOrNull()
            ?: throw NotFoundException("app version $id not found")

    /** Kept in step with [listElements] so the count always matches the rows on screen. */
    private fun countElements(viewId: String, includeArchived: Boolean = false): Int =
        Elements.selectAll()
            .where {
                (Elements.viewId eq viewId).let { base ->
                    if (includeArchived) base else base and (Elements.status eq ElementStatus.ACTIVE.name)
                }
            }
            .count().toInt()

    private fun loadLocators(elementId: String): List<LocatorDto> =
        Locators.selectAll().where { Locators.elementId eq elementId }
            .orderBy(Locators.priority to SortOrder.ASC)
            .map { it.toLocatorDto() }

    private fun ResultRow.toAppDto() = AppDto(this[Apps.id], this[Apps.name], this[Apps.platform])

    private fun ResultRow.toVersionDto() =
        AppVersionDto(this[AppVersions.id], this[AppVersions.appId], this[AppVersions.label])

    private fun ResultRow.toViewDto(elementCount: Int) = ViewDto(
        id = this[Views.id],
        appVersionId = this[Views.appVersionId],
        slug = this[Views.slug],
        description = this[Views.description],
        fingerprint = this[Views.fingerprint],
        source = ViewSource.valueOf(this[Views.viewSource]),
        status = ViewStatus.valueOf(this[Views.status]),
        screenshotBlob = this[Views.screenshotBlob],
        pageSourceBlob = this[Views.pageSourceBlob],
        elementCount = elementCount,
    )

    private fun ResultRow.toElementDto(locators: List<LocatorDto>): ElementDto {
        val bx = this[Elements.bboxX]
        val by = this[Elements.bboxY]
        val bw = this[Elements.bboxW]
        val bh = this[Elements.bboxH]
        val bbox = if (bx != null && by != null && bw != null && bh != null) BoundingBox(bx, by, bw, bh) else null
        return ElementDto(
            id = this[Elements.id],
            viewId = this[Elements.viewId],
            slug = this[Elements.slug],
            description = this[Elements.description],
            kind = ElementKind.valueOf(this[Elements.kind]),
            boundingBox = bbox,
            status = ElementStatus.valueOf(this[Elements.status]),
            locators = locators,
        )
    }

    private fun ResultRow.toLocatorDto() = LocatorDto(
        id = this[Locators.id],
        strategy = LocatorStrategy.valueOf(this[Locators.strategy]),
        value = this[Locators.value],
        priority = this[Locators.priority],
        successCount = this[Locators.successCount],
        failureCount = this[Locators.failureCount],
    )

    companion object {
        fun newId(prefix: String): String = "${prefix}_" + UUID.randomUUID().toString().replace("-", "").take(24)
        private fun now(): Long = System.currentTimeMillis()
    }
}
