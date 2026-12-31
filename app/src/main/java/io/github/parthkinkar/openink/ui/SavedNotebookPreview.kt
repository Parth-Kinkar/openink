package io.github.parthkinkar.openink.ui

import android.graphics.BitmapFactory
import android.graphics.RectF
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.parthkinkar.openink.canvas.AssetCache
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.ElementGeometry
import io.github.parthkinkar.openink.canvas.PagePainter
import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.export.ExportLayers
import io.github.parthkinkar.openink.export.PageExportLayers
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.NotebookStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

/** One bounded queue for saved notebook covers and hover previews. Snapshot on the disk
 * dispatcher; decode/render off it. A legacy cached thumb.png may still contain annotation
 * pixels from before a layer was hidden (old APK/import/interrupted save), so it is never
 * shown for a notebook with hidden layers. Rebuild from the saved visible projection. */
@OptIn(ExperimentalCoroutinesApi::class)
private val savedPreviewThread = Dispatchers.Default.limitedParallelism(1)

internal suspend fun savedNotebookPreview(store: NotebookStore, id: String, kind: NotebookKind, hover: Boolean): ImageBitmap? {
    val version = PendingLayerReads.versions.value[id]
    val registry = withContext(DiskDispatcher) { store.readLayers(id) }
    if (PendingLayerReads.pending(id)) return null
    val hidden = registry.layers.any { !it.visible }
    val image = renderPreviewOffDisk<ImageBitmap>(DiskDispatcher, savedPreviewThread) read@{
        if (PendingLayerReads.pending(id) || store.readLayers(id) != registry) return@read null
        if (!hidden && (!hover || kind == NotebookKind.CANVAS)) {
            // Keep the ordinary library bitmap cache and the default infinite-canvas path.
            val file = store.thumbnailFile(id)
            return@read { if (file.exists()) BitmapFactory.decodeFile(file.path)?.asImageBitmap() else null }
        }
        val info = store.readInfo(id)
        val assetsDir = store.assetsDir(id)
        if (kind == NotebookKind.CANVAS) {
            val tiles = store.readTiles(id).values
            val projection = ExportLayers.of(registry) { tiles.asSequence() }
            val content = projection.project(NotebookStore.RegionContent(tiles.flatMap { it.strokes }, tiles.flatMap { it.elements }))
            return@read {
                var area: RectF? = null
                fun include(r: RectF) {
                    if (!listOf(r.left, r.top, r.right, r.bottom).all(Float::isFinite)) return
                    val old = area
                    if (old == null) area = RectF(r) else old.union(r)
                }
                for (s in content.strokes) s.shape.computeBoundingBox()?.let { include(RectF(it.xMin, it.yMin, it.xMax, it.yMax)) }
                for (e in content.elements) {
                    val r = ElementGeometry.bounds(e, 0f, 0f, RectF())
                    if (e is LinkMarkElement) r.inset(-e.markSize / 2, -e.markSize / 2)
                    include(r)
                }
                val bounds = area?.apply { inset(-24f, -24f) } ?: RectF(0f, 0f, 595f, 842f)
                PagePainter.renderCanvas(info.style, content.strokes, content.elements, AssetCache(assetsDir).blocking,
                    bounds, Brushes.createOffscreenRenderer(), 360, 509).asImageBitmap()
            }
        }
        val page = info.pages.firstOrNull() ?: return@read null
        val width = hoverPreviewWidth(page.style.width, page.style.height).let { if (hover) it else minOf(360, it) }
        if (width == 0) return@read null
        // A cover with no link badge needs only the first page, even if another
        // layer is hidden. Reuse the lazy badge projection rather than decoding a
        // long PDF's entire ink on the shared disk dispatcher for every hover.
        val content = PageExportLayers(store, id, info.pages.map { it.id }, expectedLayers = registry).content(page.id)
        return@read {
            PagePainter.renderThumbnail(page.style, content.strokes, content.elements, AssetCache(assetsDir).blocking,
                Brushes.createOffscreenRenderer(), width, page.pdf?.let { assetsDir to it }).asImageBitmap()
        }
    }
    // Reject an asynchronous result if an editor changed visibility while loading or drawing.
    val current = withContext(DiskDispatcher) { store.readLayers(id) }
    return image?.takeIf { current == registry && version == PendingLayerReads.versions.value[id] && !PendingLayerReads.pending(id) }
}
