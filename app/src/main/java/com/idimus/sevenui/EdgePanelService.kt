package com.idimus.sevenui

import androidx.compose.ui.res.stringResource
import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.filled.Menu
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The Edge panel: a thin handle on the right screen edge, drawn over every app, that opens a
 * panel of favorite apps. Runs in the launcher process, which Android keeps alive as Home.
 */
class EdgePanelService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var repo: AppRepository
    private val owner = OverlayOwner()
    private var handle: View? = null
    private var handleLp: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var handleOriginDy = 0
    // Kept here, not in the panel's UI, because Back leaves these one at a time before closing the panel.
    private var adding by mutableStateOf(false)
    private var openFolder by mutableStateOf<String?>(null)
    // While pulling, the panel is out by the finger's share [pull]; after that it animates open or closed.
    private var pulling by mutableStateOf(false)
    private var pull by mutableFloatStateOf(0f)
    private var closing by mutableStateOf(false)
    private var editing by mutableStateOf(false)
    // Kept between openings so the panel slides out already filled.
    private var apps by mutableStateOf<Map<String, AppEntry>>(emptyMap())
    private var loaded by mutableStateOf(false)
    private val icons = mutableStateMapOf<String, ImageBitmap>()
    private val scope = MainScope()
    private var refresh: Job? = null
    private var callback: LauncherApps.Callback? = null
    private val handleHeightPx get() = (120 * resources.displayMetrics.density).roundToInt()
    // A service's own resources can hold stale display metrics after a restart; the window manager's are current.
    private val screenH get() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wm.currentWindowMetrics.bounds.height()
        else resources.displayMetrics.heightPixels

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        repo = AppRepository(this)
        owner.start()
        callback = repo.registerCallback { packages ->
            fun changed(key: String) = packages.any { key.startsWith("$it/") }
            icons.keys.removeAll(::changed)
            if (editing || panelKeys().any(::changed)) refreshApps()
        }
        if (AndroidSettings.canDrawOverlays(this)) showHandle() else stopSelf()
    }

    // Runs when the service starts, on every return to the launcher, and after it adds an app to the panel.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!loaded || panelKeys().any { it !in apps || it !in icons }) refreshApps()
        return super.onStartCommand(intent, flags, startId)
    }

    /** All apps while editing, to pick new ones from; otherwise only those in the panel. */
    private fun refreshApps() {
        refresh?.cancel()
        refresh = scope.launch {
            val packages = if (editing) null else panelKeys().map { it.substringBefore('/') }.toSet()
            val list = withContext(Dispatchers.IO) { repo.loadAll(packages) }.sortedBy { it.label.lowercase() }
            apps = list.associateBy { it.key }
            EdgePrefs.rename(this@EdgePanelService, apps.keys)
            loaded = true
            loadIcons(panelKeys())
            if (editing) loadIcons(apps.keys)
        }
    }

    private fun setEditMode(on: Boolean) {
        if (editing == on) return
        editing = on
        if (!on) icons.keys.retainAll(panelKeys())
        refreshApps()
    }

    private fun panelKeys() = EdgePrefs.load(this).flatMap { it.apps }.toSet()

    private suspend fun loadIcons(keys: Collection<String>) {
        val missing = keys.filter { it !in icons }.mapNotNull { apps[it] }
        val iconPx = (48 * resources.displayMetrics.density).roundToInt()
        for (e in missing) icons[e.key] = withContext(Dispatchers.Default) { repo.loadIcon(e, iconPx) }
    }

    override fun onDestroy() {
        scope.cancel()
        callback?.let(repo::unregisterCallback)
        handle?.let(wm::removeView)
        panel?.let(wm::removeView)
        owner.stop()
        super.onDestroy()
    }

    private fun overlayType() = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    @SuppressLint("ClickableViewAccessibility")
    private fun showHandle() {
        val d = resources.displayMetrics.density
        val left = EdgePrefs.onLeft(this)
        val edge = if (left) Gravity.START else Gravity.END
        val view = View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 4 * d
                setColor(0x99FFFFFF.toInt())
            }
        }
        // The touch area is wider than the visible bar so it is easy to hit.
        val container = FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams((6 * d).roundToInt(), FrameLayout.LayoutParams.MATCH_PARENT, edge))
            // Otherwise the system Back gesture claims swipes that start at the screen edge.
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                v.systemGestureExclusionRects = listOf(android.graphics.Rect(0, 0, v.width, v.height))
            }
        }
        var downX = 0f
        var swiped = false
        var velocity: VelocityTracker? = null
        val slop = 8 * d
        container.setOnTouchListener { _, e ->
            // Away from the edge is positive, whichever side the handle is on.
            val away = if (left) 1 else -1
            val travel = (e.rawX - downX) * away
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    swiped = false
                    velocity?.recycle()
                    velocity = VelocityTracker.obtain().apply { addMovement(e) }
                }
                MotionEvent.ACTION_MOVE -> {
                    velocity?.addMovement(e)
                    if (!swiped && panel == null && travel > slop) {
                        swiped = true
                        openPanel(pulled = true)
                    }
                    if (pulling) pull = ((travel - slop) / (PANEL_WIDTH * d)).coerceIn(0f, 1f)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocity?.addMovement(e)
                    velocity?.computeCurrentVelocity(1000)
                    val speed = (velocity?.xVelocity ?: 0f) * away / d
                    velocity?.recycle()
                    velocity = null
                    val tapped = e.actionMasked == MotionEvent.ACTION_UP && !swiped && kotlin.math.abs(travel) < slop
                    if (pulling) {
                        // A flick decides by its direction, a slow release by how far the panel is out.
                        releasePanel(open = if (kotlin.math.abs(speed) > 400) speed > 0 else pull > 0.4f)
                    } else if (tapped && panel == null && !EdgePrefs.swipeOnly(this)) {
                        openPanel(pulled = false)
                    }
                }
            }
            true
        }
        val lp = WindowManager.LayoutParams(
            (20 * d).roundToInt(), handleHeightPx, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = edge or Gravity.TOP
            y = handleTop(EdgePrefs.handleY(this@EdgePanelService))
        }
        wm.addView(container, lp)
        handle = container
        handleLp = lp
        updateHandleVisibility()
    }

    // Stored as a fraction of screen height so it survives rotation and other screen sizes.
    private fun handleTop(fraction: Float) =
        (fraction * screenH).roundToInt().coerceIn(0, (screenH - handleHeightPx).coerceAtLeast(0))

    private fun moveHandle(fraction: Float) {
        val lp = handleLp ?: return
        lp.y = handleTop(fraction)
        handle?.let { wm.updateViewLayout(it, lp) }
    }

    /** Dim and blur behind the panel, from 0 (as when closed) to 1. */
    private fun setBackdrop(level: Float) {
        val lp = panelLp ?: return
        lp.dimAmount = 0.3f * level
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) lp.blurBehindRadius = (40 * level).roundToInt()
        panel?.let { wm.updateViewLayout(it, lp) }
    }

    private fun releasePanel(open: Boolean) {
        closing = !open
        pulling = false
        updateHandleVisibility()
    }

    private fun openPanel(pulled: Boolean) {
        pulling = pulled
        pull = 0f
        closing = false
        // The handle window is laid out below the status bar, the full-screen panel from the very top.
        handle?.let { h ->
            val loc = IntArray(2)
            h.getLocationOnScreen(loc)
            handleOriginDy = loc[1] - (handleLp?.y ?: loc[1])
        }
        val compose = ComposeView(this).apply { setContent { EdgePanel(::closePanel) } }
        // Back has to close the panel; the window is focusable only for that.
        val root = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    if (adding) adding = false else if (openFolder != null) openFolder = null else closePanel()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            // Compose looks the owners up from the window's root view.
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            addView(compose)
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, overlayType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT,
        ).apply {
            dimAmount = 0f
            // The panel moves up by itself while a folder is renamed; panning would move it twice.
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            // Otherwise a camera cutout pushes the window below the status bar and the positions shift.
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                blurBehindRadius = 0
            }
        }
        wm.addView(root, lp)
        panel = root
        panelLp = lp
        updateHandleVisibility()
    }

    private fun closePanel() {
        panel?.let(wm::removeView)
        panel = null
        pulling = false
        adding = false
        openFolder = null
        setEditMode(false)
        updateHandleVisibility()
    }

    // The reference design shows no Edge handle in landscape.
    private fun isLandscape() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun updateHandleVisibility() {
        // During a pull the handle is only made invisible: hiding its window would cancel the finger's gesture.
        handle?.alpha = if (panel == null) 1f else 0f
        handle?.visibility = if ((panel == null || pulling) && !isLandscape()) View.VISIBLE else View.GONE
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isLandscape()) closePanel() else updateHandleVisibility()
        moveHandle(EdgePrefs.handleY(this))
        // App names change with the system language.
        refreshApps()
    }

    @Composable
    private fun EdgePanel(onClose: () -> Unit) {
        var entries by remember { mutableStateOf(EdgePrefs.load(this)) }
        val drag = remember { EdgeDrag() }

        // Loading the apps may have renamed some entries.
        LaunchedEffect(apps) { entries = EdgePrefs.load(this@EdgePanelService) }
        fun save(e: List<EdgeEntry>) {
            entries = e
            EdgePrefs.save(this, e)
        }
        val open = entries.firstOrNull { it.key == openFolder && it.folder != null }
        // A folder that fell apart is no longer open, or Back would first "close" it.
        LaunchedEffect(open == null) { if (open == null) openFolder = null }
        var renaming by remember { mutableStateOf(false) }
        val rootGrid = rememberLazyGridState()

        val left = remember { EdgePrefs.onLeft(this) }
        var fraction by remember { mutableFloatStateOf(EdgePrefs.handleY(this)) }
        var panelH by remember { mutableIntStateOf(0) }
        var moving by remember { mutableStateOf(false) }
        var moveButtonPos by remember { mutableStateOf(IntOffset.Zero) }
        val margin = (12 * resources.displayMetrics.density).roundToInt()
        val out = remember { Animatable(0f) }
        LaunchedEffect(pulling, closing) {
            if (pulling) {
                snapshotFlow { pull }.collect { out.snapTo(it) }
            } else {
                out.animateTo(if (closing) 0f else 1f, tween(200))
                if (closing) onClose()
            }
        }
        // In steps, as every change of the backdrop is a window update.
        LaunchedEffect(Unit) { snapshotFlow { (out.value * 10).roundToInt() / 10f }.collect { setBackdrop(it) } }
        BoxWithConstraints(
            Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } },
            contentAlignment = if (left) Alignment.TopStart else Alignment.TopEnd,
        ) {
            // The handle window starts right below the status bar, so its origin is the top limit.
            val minTop = handleOriginDy + margin
            val maxBottom = constraints.maxHeight - margin
            val maxPanelH = with(LocalDensity.current) { (maxBottom - minTop).coerceAtLeast(0).toDp() }
            if (moving) {
                // A stand-in for the real handle window, which stays hidden while the panel is open.
                Box(
                    Modifier
                        .offset { IntOffset(0, handleTop(fraction) + handleOriginDy) }
                        .width(6.dp)
                        .height(120.dp)
                        .background(Color(0x99FFFFFF), RoundedCornerShape(4.dp))
                )
                // The move button stays visible under the finger; the hidden panel still lays it out.
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .offset { moveButtonPos }
                        .size(36.dp)
                        .background(Color(0xE6202023), CircleShape)
                        .background(Color.White.copy(alpha = 0.12f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Menu, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
            }
            Box(Modifier.offset { IntOffset(((1 - out.value) * PANEL_WIDTH.dp.toPx()).roundToInt() * if (left) -1 else 1, 0) }) {
                Column(
                    Modifier
                        // Hidden, not removed, so the drag gesture on the move button keeps running.
                        .alpha(if (moving) 0f else 1f)
                        // The panel opens centered on the handle, kept between the system bars.
                        .offset {
                            val center = handleTop(fraction) + handleOriginDy + handleHeightPx / 2
                            val maxTop = (maxBottom - panelH).coerceAtLeast(minTop)
                            // At the top the folder name stays clear of the keyboard.
                            IntOffset(0, if (renaming) minTop else (center - panelH / 2).coerceIn(minTop, maxTop))
                        }
                        .onSizeChanged { panelH = it.height }
                        .padding(horizontal = 12.dp)
                        .width(if (adding) 260.dp else (PANEL_WIDTH - 24).dp)
                        .heightIn(max = maxPanelH)
                        .background(Color(0xE6202023), RoundedCornerShape(34.dp))
                        .pointerInput(Unit) { detectTapGestures { } }
                        .padding(vertical = 16.dp, horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (adding) {
                        val used = entries.flatMap { it.apps }.toSet()
                        AddList(apps.values.filter { it.key !in used }, icons, Modifier.weight(1f, fill = false)) {
                            save(if (open != null) entries.withItems(open.key, open.apps + it) else entries + EdgeEntry(it))
                        }
                        Spacer(Modifier.height(8.dp))
                        PanelButton(Icons.Filled.Check) { adding = false }
                        return@Column
                    }
                    // Uninstalled apps stay stored but hidden, so an app that comes back is in its old place.
                    val shown = (open?.apps?.map { EdgeEntry(it) } ?: entries).mapNotNull { e ->
                        if (e.folder == null) e.takeIf { it.key in apps }
                        else e.copy(folder = e.folder.copy(items = e.apps.filter(apps::containsKey))).takeIf { it.apps.isNotEmpty() }
                    }.associateBy { it.key }
                    if (open != null) {
                        FolderHeader(
                            open, editing, drag,
                            onBack = { openFolder = null },
                            onRenaming = { renaming = it },
                            onRename = { name ->
                                save(entries.map { if (it.key == open.key) it.copy(folder = it.folder?.copy(name = name)) else it })
                            },
                        )
                    } else if (shown.isEmpty() && loaded) {
                        Text(stringResource(R.string.edge_panel_empty), color = Color(0xFFBBBBBB), fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                    }
                    key(open?.key) {
                        // Only the apps scroll; the buttons below keep their place.
                        EdgePanelGrid(
                            shown.keys.toList(), editing, drag,
                            onMove = { k, target ->
                                save(if (open != null) entries.withItems(open.key, shiftInFolder(open, k, target)) else entries.moved(k, target))
                            },
                            canMerge = { open == null && !isFolderKey(it) },
                            onMerge = { k, target -> save(entries.merged(k, target)) },
                            onMoveOut = if (open == null) null else { k -> save(entries.movedOut(open.key, k)) },
                            modifier = Modifier.weight(1f, fill = false),
                            grid = if (open == null) rootGrid else rememberLazyGridState(),
                        ) { k ->
                            val e = shown[k] ?: return@EdgePanelGrid
                            EdgeItem(
                                e, e.folder?.name ?: apps.getValue(k).label, icons,
                                editing = editing,
                                tappable = drag.key == null && (e.folder != null || !editing),
                                mergeTarget = drag.mergeTarget == k,
                                onRemove = {
                                    save(if (open != null) entries.withItems(open.key, open.apps - k) else entries.filter { it.key != k })
                                },
                            ) {
                                if (e.folder != null) {
                                    openFolder = k
                                } else {
                                    repo.launch(apps.getValue(k), null)
                                    onClose()
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (editing) {
                            MoveButton(
                                onPlaced = { moveButtonPos = it },
                                onStart = {
                                    moving = true
                                    // The screen shows as it will when the panel is closed.
                                    setBackdrop(0f)
                                },
                                onDrag = { dy ->
                                    val max = (screenH - handleHeightPx).toFloat() / screenH
                                    fraction = (fraction + dy / screenH).coerceIn(0f, max)
                                    moveHandle(fraction)
                                },
                                onDone = {
                                    moving = false
                                    setBackdrop(1f)
                                    EdgePrefs.setHandleY(this@EdgePanelService, fraction)
                                },
                            )
                            PanelButton(Icons.Filled.Add) { adding = true }
                        }
                        PanelButton(if (editing) Icons.Filled.Check else Icons.Filled.Edit) { setEditMode(!editing) }
                    }
                }
            }
        }
    }

    /** Back and the name; while one of the folder's apps is dragged, the place to drop it outside. */
    @Composable
    private fun FolderHeader(
        entry: EdgeEntry, editing: Boolean, drag: EdgeDrag,
        onBack: () -> Unit, onRenaming: (Boolean) -> Unit, onRename: (String) -> Unit,
    ) {
        val name = entry.folder?.name.orEmpty()
        val row = Modifier.fillMaxWidth().height(44.dp)
        if (drag.key != null) {
            Box(
                row.background(Color.White.copy(alpha = if (drag.above) 0.3f else 0.12f), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.edge_panel_move_out), color = Color.White, fontSize = 12.sp, lineHeight = 14.sp,
                    textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.padding(horizontal = 6.dp))
            }
            return
        }
        Row(row, verticalAlignment = Alignment.CenterVertically) {
            PanelButton(Icons.AutoMirrored.Filled.ArrowBack, onBack)
            Spacer(Modifier.width(8.dp))
            if (!editing) {
                Text(name, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                return@Row
            }
            var text by remember(entry.key) { mutableStateOf(name) }
            val focus = LocalFocusManager.current
            DisposableEffect(Unit) { onDispose { onRenaming(false) } }
            BasicTextField(
                value = text,
                onValueChange = {
                    text = it
                    onRename(it)
                },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                cursorBrush = SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { onRenaming(it.isFocused) }
                    .background(Color.White.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 7.dp),
            )
        }
    }

    @Composable
    private fun EdgeItem(
        entry: EdgeEntry, label: String, icons: Map<String, ImageBitmap>,
        editing: Boolean, tappable: Boolean, mergeTarget: Boolean, onRemove: () -> Unit, onTap: () -> Unit,
    ) {
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Column(
                Modifier.fillMaxWidth().clickable(enabled = tappable, onClick = onTap),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val scale by animateFloatAsState(if (mergeTarget) 1.15f else 1f, label = "mergeScale")
                Box(
                    Modifier.scale(scale)
                        .background(Color.White.copy(alpha = if (mergeTarget) 0.3f else 0f), RoundedCornerShape(14.dp)),
                ) {
                    if (entry.folder != null) FolderIcon(icons, entry.folder, 48.dp) else AppIcon(icons[entry.key], 48.dp)
                }
                Text(label,color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp, start = 2.dp, end = 2.dp))
            }
            if (editing) {
                Box(
                    Modifier.align(Alignment.TopEnd).size(22.dp).background(Color(0xFF3A3A3D), CircleShape).clickable(onClick = onRemove),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Clear, null, tint = Color.White, modifier = Modifier.size(14.dp)) }
            }
        }
    }

    @Composable
    private fun AddList(candidates: Collection<AppEntry>, icons: Map<String, ImageBitmap>, modifier: Modifier, onAdd: (String) -> Unit) {
        LazyColumn(modifier.fillMaxWidth()) {
            items(candidates.toList(), key = { it.key }) { e ->
                Row(
                    Modifier.fillMaxWidth().clickable { onAdd(e.key) }.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(icons[e.key], 32.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(e.label, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    @Composable
    private fun PanelButton(icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
        Box(
            Modifier.size(36.dp).background(Color.White.copy(alpha = 0.12f), CircleShape).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
    }

    @Composable
    private fun MoveButton(onPlaced: (IntOffset) -> Unit, onStart: () -> Unit, onDrag: (Float) -> Unit, onDone: () -> Unit) {
        Box(
            Modifier.onGloballyPositioned { onPlaced(it.positionInRoot().round()) }.size(36.dp).background(Color.White.copy(alpha = 0.12f), CircleShape).pointerInput(Unit) {
                detectVerticalDragGestures(onDragStart = { onStart() }, onDragEnd = onDone, onDragCancel = onDone) { change, dy ->
                    change.consume()
                    onDrag(dy)
                }
            },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Menu, stringResource(R.string.edge_panel_move), tint = Color.White, modifier = Modifier.size(20.dp)) }
    }

    companion object {
        /** In dp, with the 12 dp margin on each side. */
        private const val PANEL_WIDTH = 192

        fun sync(context: Context, enabled: Boolean) {
            val intent = Intent(context, EdgePanelService::class.java)
            if (enabled && AndroidSettings.canDrawOverlays(context)) context.startService(intent)
            else context.stopService(intent)
        }
    }
}

/** Edge panel apps, shared between the launcher and the service through preferences. */
object EdgePrefs {
    private const val KEY = "edge_panel_apps"

    /** Read straight from preferences: the service runs apart from the launcher's [Settings]. */
    fun onLeft(context: Context) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("edge_panel_left", false)

    fun swipeOnly(context: Context) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("edge_panel_swipe_only", false)

    // Kept as an Int (per mille of screen height): Backup only carries Boolean, Int and String.
    fun handleY(context: Context) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("edge_panel_y", 300) / 1000f

    fun setHandleY(context: Context, fraction: Float) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putInt("edge_panel_y", (fraction * 1000).roundToInt()).apply()
    }

    fun load(context: Context): List<EdgeEntry> =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString(KEY, null)
            ?.split('\n')?.filter { it.isNotEmpty() }?.mapNotNull(EdgeEntry::decode).orEmpty()

    fun save(context: Context, entries: List<EdgeEntry>) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putString(KEY, entries.joinToString("\n", transform = EdgeEntry::encode)).apply()
    }

    /** Follows apps that switched their launcher activity; see [LayoutOps.renames]. */
    fun rename(context: Context, alive: Collection<String>): List<EdgeEntry> {
        val entries = load(context)
        val renames = LayoutOps.renames(entries.flatMap { it.apps }, alive)
        if (renames.isEmpty()) return entries
        fun r(k: String) = renames[k] ?: k
        val renamed = entries.map { e ->
            if (e.folder == null) EdgeEntry(r(e.key)) else e.copy(folder = e.folder.copy(items = e.folder.items.map(::r)))
        }
        save(context, renamed)
        return renamed
    }

    fun add(context: Context, key: String) {
        val current = load(context)
        if (current.none { key in it.apps }) save(context, current + EdgeEntry(key))
    }
}

/** Lifecycle and saved-state owner so Compose can run inside an overlay window of a service. */
private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    fun start() {
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun stop() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
