package art.calebstew.launcher.ui

/**
 * What a long-press has done to a home screen widget, as on Pixel:
 *
 *  - long-press: the widget is [Held] (lifted, ready to move);
 *  - moving past touch slop drags it ([onDragStart]), and nothing stays selected;
 *  - letting go without moving [Selected]s it: resize handles (if it's resizable) and its menu;
 *  - dragging a handle hides the menu ([onHandlePressed]); the handles stay;
 *  - tapping anywhere else, Home, back, opening the drawer or changing page deselects
 *    ([None]).
 *
 * Pure state, so the transitions can be unit-tested; [WidgetUi] holds the current value.
 */
sealed interface WidgetSelection {
    /** The widget this is about, or null for [None]. */
    val appWidgetId: Int?

    data object None : WidgetSelection {
        override val appWidgetId: Int? get() = null
    }

    /** Long-pressed, finger still down and not yet moved. */
    data class Held(override val appWidgetId: Int) : WidgetSelection

    /** Let go without moving: in resize mode, with its menu shown while [menu]. */
    data class Selected(override val appWidgetId: Int, val menu: Boolean = true) : WidgetSelection

    /** [id] was long-pressed. Any other selection ends. */
    fun onLongPress(id: Int): WidgetSelection = Held(id)

    /** The held widget is being dragged: a move, so no menu or handles. */
    fun onDragStart(): WidgetSelection = None

    /**
     * The finger that long-pressed [id] went up, or was [cancelled] (lost to a parent, or the
     * widget left the screen). Lifting without having moved selects it.
     */
    fun onRelease(id: Int, cancelled: Boolean): WidgetSelection = when {
        this !is Held || appWidgetId != id -> this
        cancelled -> None
        else -> Selected(id)
    }

    /** A resize handle was pressed: the menu goes, the handles stay. */
    fun onHandlePressed(): WidgetSelection = if (this is Selected) copy(menu = false) else this

    /** Only widgets in [ids] are still shown. */
    fun retain(ids: Set<Int>): WidgetSelection = if (appWidgetId == null || appWidgetId in ids) this else None
}
