package com.gnsic.eleventhsec.render

import android.content.Context
import com.gnsic.eleventhsec.core.model.ImageContent
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.VideoContent
import com.gnsic.eleventhsec.core.plan.ClipPlan
import com.gnsic.eleventhsec.core.plan.FramePlanner
import com.gnsic.eleventhsec.core.plan.LayerPlan
import com.gnsic.eleventhsec.gl.Compositor
import com.gnsic.eleventhsec.gl.GlImage
import com.gnsic.eleventhsec.gl.StillTextures
import com.gnsic.eleventhsec.media.VideoFrames
import java.util.concurrent.Executor

/**
 * Projenin tek karesini üretir: planlar, videoları ve görselleri hazırlar, GPU'da birleştirir.
 * Önizleme de dışa aktarma da yalnızca bu sınıfla çizer; aralarındaki tek fark çıktı boyutudur.
 */
class FrameRenderer(
    context: Context,
    private val canvasWidth: Int,
    private val canvasHeight: Int,
    realtime: Boolean,
    cacheBytes: Long = 0,
    /** Görselleri arka planda çözmek için; null ise (dışa aktarma) çizim onları bekler. */
    loader: Executor? = null,
    onStillLoaded: () -> Unit = {},
) : AutoCloseable {

    class Prepared internal constructor(
        val project: Project,
        val frame: Int,
        val plan: List<LayerPlan>,
        val pixelScale: Float,
        internal val shot: VideoFrames.Shot,
    )

    val compositor = Compositor(context)
    val videos = VideoFrames(context, compositor, realtime, cacheBytes)
    val stills = StillTextures(context, canvasWidth, canvasHeight, loader, onStillLoaded)

    /** [frame] için gereken medyayı ister, beklemez. [pixelScale]: bir proje pikselinin çıktıdaki boyutu. */
    fun prepare(project: Project, frame: Int, pixelScale: Float, browsing: Boolean = false): Prepared {
        val plan = FramePlanner.plan(project, frame)
        return Prepared(project, frame, plan, pixelScale, videos.request(project, plan, pixelScale, browsing))
    }

    /** [frame] karesinden sonraki [horizon] karede ilk kez görünecek video ve görselleri şimdiden hazırlar. */
    fun anticipate(project: Project, frame: Int, pixelScale: Float, horizon: Int) {
        videos.anticipate(project, frame, horizon)
        for (clip in FramePlanner.upcomingImages(project, frame, horizon)) {
            project.assets[(clip.content as ImageContent).assetId]?.let { stills.image(it, clip.scale * pixelScale) }
        }
    }

    fun isReady(prepared: Prepared): Boolean = videos.isReady(prepared.shot)

    fun await(prepared: Prepared, timeoutMs: Long): Boolean = videos.await(prepared.shot, timeoutMs)

    fun draw(prepared: Prepared, framebuffer: Int, width: Int, height: Int) {
        compositor.draw(prepared.plan, canvasWidth, canvasHeight, framebuffer, width, height) { image(prepared, it) }
        stills.endFrame()
    }

    private fun image(prepared: Prepared, clip: ClipPlan): GlImage? {
        val scale = clip.scale * prepared.pixelScale
        return when (val content = clip.content) {
            is VideoContent -> videos.image(prepared.shot, clip)
            is ImageContent -> prepared.project.assets[content.assetId]?.let { stills.image(it, scale) }
            is TextContent -> stills.text(content, scale)
            else -> null
        }
    }

    override fun close() {
        videos.close()
        stills.close()
        compositor.close()
    }
}
