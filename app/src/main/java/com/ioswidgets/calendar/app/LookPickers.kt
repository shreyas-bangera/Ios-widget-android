package com.ioswidgets.calendar.app

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.ioswidgets.calendar.Cover
import com.ioswidgets.calendar.Face
import com.ioswidgets.calendar.Kind
import com.ioswidgets.calendar.Look
import com.ioswidgets.calendar.Looks
import com.ioswidgets.calendar.R
import com.ioswidgets.calendar.Scene

/** Form rows for an event's picture and icon, each opening a grid of choices. */
class LookPickers(
    private val shell: Shell,
    private var look: Look,
    /** What the title suggests, and the event's colour. Both can change while the event is being edited. */
    private val automatic: () -> Kind,
    private val color: () -> Int,
    private val onPick: (Look) -> Unit,
) {
    private val context = shell.context
    private val looks = Looks(context)
    private val pictureName = value()
    private val iconName = value()
    private val iconShown = ImageView(context)
    private val pictures = context.column { setPadding(12.dp, 4.dp, 12.dp, 12.dp) }
    private val icons = context.column { setPadding(10.dp, 4.dp, 10.dp, 12.dp) }
    private val pictureGrid = Expander(context, pictures)
    private val iconGrid = Expander(context, icons)
    private val tiles = ArrayList<Pair<Cover, View>>()
    private val cells = ArrayList<Pair<Kind?, View>>()

    private fun value() = context.text("", 17f, Face.REGULAR, Ui.colors.secondary).apply { maxLines = 1 }

    fun addTo(group: Group, toggle: (Expander) -> Unit = { it.toggle() }) {
        group.opener(R.string.image, R.drawable.ic_image, pictureName, pictureGrid) {
            fillPictures()
            toggle(pictureGrid)
        }
        val shown = context.line {
            addView(iconShown, LinearLayout.LayoutParams(18.dp, 18.dp).apply { marginEnd = 8.dp })
            addView(iconName)
        }
        group.opener(R.string.icon, R.drawable.ic_shapes, shown, iconGrid) {
            if (cells.isEmpty()) fillIcons()
            toggle(iconGrid)
        }
        refresh()
    }

    /** Call when the title or colour has changed. */
    fun refresh() {
        val kind = look.kind ?: automatic()
        pictureName.text = when (val cover = look.cover) {
            Cover.Auto -> context.getString(R.string.automatic)
            Cover.None -> context.getString(R.string.none)
            Cover.Tinted -> context.getString(R.string.event_color)
            is Cover.Picture -> context.getString(cover.scene.label)
            is Cover.Photo -> context.getString(R.string.your_photo)
        }
        iconShown.setImageResource(kind.icon)
        iconShown.imageTintList = android.content.res.ColorStateList.valueOf(Ui.colors.accent(color()))
        iconName.text = context.getString(if (look.kind == null) R.string.automatic else kind.label)
        for ((cover, view) in tiles) mark(view, cover == look.cover || cover is Cover.Photo && look.cover is Cover.Photo, 14f)
        for ((choice, view) in cells) mark(view, choice == look.kind, 12f)
    }

    private fun mark(view: View, chosen: Boolean, radius: Float) {
        view.isSelected = chosen
        view.foreground = if (!chosen) null else GradientDrawable().apply {
            cornerRadius = radius.dp
            setStroke(2.5f.dp.toInt(), Ui.colors.tint)
        }
    }

    private fun pick(next: Look) {
        look = next
        refresh()
        onPick(next)
    }

    /** Filled each time it opens, so that the tinted tile has the event's present colour and icon. */
    private fun fillPictures() {
        if (pictureGrid.open) return
        pictures.removeAllViews()
        tiles.clear()
        val photo = look.cover as? Cover.Photo
        val all: List<View> = listOf(
            tile(Cover.Auto, context.getString(R.string.automatic)),
            tile(Cover.None, context.getString(R.string.none)),
            tile(photo ?: Cover.Photo(""), context.getString(R.string.choose_photo)),
            tile(Cover.Tinted, context.getString(R.string.event_color)),
        ) + Scene.entries.map { tile(Cover.Picture(it), context.getString(it.label)) }
        grid(pictures, all, 3, 66)
        refresh()
    }

    private fun tile(cover: Cover, name: String): View = FrameLayout(context).apply {
        background = rounded(Ui.colors.field, 14f)
        clipToOutline = true
        val picture = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        addView(picture, FrameLayout.LayoutParams(MATCH, MATCH))
        val icon = when (cover) {
            Cover.Auto -> R.drawable.ic_sparkle
            Cover.None -> R.drawable.ic_close
            is Cover.Photo -> R.drawable.ic_image
            else -> 0
        }
        if (cover == Cover.Tinted) picture.setImageDrawable(TintedCover(context, color(), look.kind ?: automatic()))
        val pictured = cover is Cover.Picture || cover is Cover.Photo && cover.file.isNotEmpty()
        if (pictured) {
            val app = context.applicationContext
            shell.store.fetch({ Covers.load(app, cover, 270) }) { result -> result.getOrNull()?.let(picture::setImageBitmap) }
        } else if (icon != 0) {
            addView(context.column {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(context.icon(icon, Ui.colors.label, 20))
                addView(context.text(name, 12f, Face.MEDIUM).apply { maxLines = 1 }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = 6.dp })
            }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        }
        contentDescription = name
        tiles += cover to this
        springy()
        onTap { if (cover is Cover.Photo) choosePhoto() else pick(look.copy(cover = cover)) }
    }

    private fun choosePhoto() = shell.pickPhoto { uri ->
        shell.store.fetch({ looks.keep(uri) }) { result ->
            val photo = result.getOrNull() ?: return@fetch shell.notice(R.string.bad_photo)
            pick(look.copy(cover = photo))
        }
    }

    private fun fillIcons() {
        val all = (listOf(null) + Kind.entries).map { kind ->
            FrameLayout(context).apply {
                background = pressable(Ui.colors.field, 12f)
                addView(context.icon(kind?.icon ?: R.drawable.ic_sparkle), FrameLayout.LayoutParams(22.dp, 22.dp, Gravity.CENTER))
                contentDescription = context.getString(kind?.label ?: R.string.automatic)
                cells += kind to this
                springy()
                onTap { pick(look.copy(kind = kind)) }
            }
        }
        grid(icons, all, 7, 42)
        refresh()
    }

    private fun grid(into: LinearLayout, views: List<View>, columns: Int, height: Int) {
        for (row in views.chunked(columns)) into.addView(context.line {
            for (view in row) addView(view, LinearLayout.LayoutParams(0, height.dp, 1f).apply { setMargins(4.dp, 4.dp, 4.dp, 4.dp) })
            repeat(columns - row.size) { addView(View(context), LinearLayout.LayoutParams(0, height.dp, 1f).apply { setMargins(4.dp, 0, 4.dp, 0) }) }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
    }
}
