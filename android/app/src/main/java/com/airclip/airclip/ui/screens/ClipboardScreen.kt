package com.airclip.airclip.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.net.Uri
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Image
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import com.airclip.airclip.imageDisplayName
import com.airclip.airclip.R
import com.airclip.airclip.AirclipIdentity
import com.airclip.airclip.ClipItemRecord
import com.airclip.airclip.ClipKind
import com.airclip.airclip.ClipLayoutStyle
import com.airclip.airclip.ImageClipboard
import com.airclip.airclip.MainViewModel
import com.airclip.airclip.SyncEngine
import com.airclip.airclip.FILE_PREVIEW_MAX_BYTES
import com.airclip.airclip.FILE_AUTO_DOWNLOAD_MAX_BYTES
import com.airclip.airclip.SyncMode
import com.airclip.airclip.parseClipboardColor
import com.airclip.airclip.normalizedWebUrl
import com.airclip.airclip.ui.theme.*
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.io.File
import java.util.*
import android.media.MediaPlayer
import android.widget.MediaController
import android.widget.VideoView
import androidx.core.content.FileProvider
import androidx.activity.compose.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

// ── Screen ────────────────────────────────────────────────────────────────────

private val BearyFontFamily = FontFamily(Font(R.font.beary))
private val AddMenuEaseOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val darkPreviewFill = Color(0xFF131415)
private val darkPreviewBorder = Color(0xFF272829)
private val ImagePreviewCache = object : LruCache<String, Bitmap>(16 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = (value.allocationByteCount / 1024).coerceAtLeast(1)
}
private val FileThumbnailCache = object : LruCache<String, Bitmap>(8 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = (value.allocationByteCount / 1024).coerceAtLeast(1)
}

private data class ClipboardFeedGroups(
    val all: List<ClipItemRecord>,
    val today: List<ClipItemRecord>,
    val yesterday: List<ClipItemRecord>,
    val thisWeek: List<ClipItemRecord>,
    val earlier: List<ClipItemRecord>,
)

private enum class SearchFilterType(val title: String, @DrawableRes val iconRes: Int) {
    TEXT("Text", R.drawable.ic_filter_type_text_stroke),
    LINK("Link", R.drawable.ic_filter_type_link_stroke),
    IMAGE("Image", R.drawable.ic_filter_type_image_stroke),
    AUDIO("Audio", R.drawable.ic_filter_type_audio_stroke),
    VIDEO("Video", R.drawable.ic_filter_type_video_stroke),
    FILE("File", R.drawable.ic_filter_type_file_stroke),
    COLOR("Color", R.drawable.ic_filter_type_color_stroke);

    fun matches(record: ClipItemRecord): Boolean {
        val kind = recordKind(record)
        val isAudio = record.file?.let { isAudioFile(it.name, it.mimeType) } == true
        val isVideo = record.file?.let { isVideoFile(it.name, it.mimeType) } == true
        return when (this) {
            TEXT -> kind == ClipKind.TEXT
            LINK -> kind == ClipKind.URL
            IMAGE -> kind == ClipKind.IMAGE
            AUDIO -> kind == ClipKind.FILE && isAudio
            VIDEO -> kind == ClipKind.FILE && isVideo
            FILE -> kind == ClipKind.FILE && !isAudio && !isVideo
            COLOR -> kind == ClipKind.COLOR
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ClipboardScreen(
    viewModel: MainViewModel,
    uiState: ClipboardTabUiState,
    layoutStyle: ClipLayoutStyle,
    listState: LazyListState,
    savedTab: Boolean,
    onSearchActiveChange: (Boolean) -> Unit,
) {
    val c = LocalAirclipColors.current
    val alertHostState = LocalAirclipAlertHostState.current
    val context = LocalContext.current
    val headerHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 72.dp
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf<SearchFilterType?>(null) }
    var searchExpanded by remember { mutableStateOf(false) }
    var filtersVisible by remember { mutableStateOf(false) }
    var previewRecord by remember { mutableStateOf<ClipItemRecord?>(null) }
    val galleryState = rememberLazyStaggeredGridState()
    BackHandler(enabled = searchExpanded) {
        searchExpanded = false
    }
    LaunchedEffect(searchExpanded) {
        onSearchActiveChange(searchExpanded)
        if (!searchExpanded) {
            delay(200)
            searchQuery = ""
            selectedFilter = null
            filtersVisible = false
        }
    }
    DisposableEffect(Unit) {
        onDispose { onSearchActiveChange(false) }
    }
    val pullToRefreshState = rememberPullToRefreshState(
        enabled = {
            !searchExpanded &&
                if (layoutStyle == ClipLayoutStyle.GALLERY) {
                    galleryState.firstVisibleItemIndex == 0 && galleryState.firstVisibleItemScrollOffset == 0
                } else {
                    listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                }
        },
    )

    LaunchedEffect(pullToRefreshState.isRefreshing) {
        if (pullToRefreshState.isRefreshing) {
            viewModel.onRefreshClipboard { pullToRefreshState.endRefresh() }
        }
    }

    val groupedItems = remember(uiState.clipHistory, selectedFilter, savedTab, searchQuery) {
        val now = System.currentTimeMillis()
        val filtered = uiState.clipHistory
            .asSequence()
            .filter { selectedFilter?.matches(it) ?: true }
            .filter { !savedTab || it.isSaved }
            .filter { searchQuery.isBlank() || recordMatchesSearch(it, searchQuery) }
            .toList()

        val today = ArrayList<ClipItemRecord>()
        val yesterday = ArrayList<ClipItemRecord>()
        val thisWeek = ArrayList<ClipItemRecord>()
        val earlier = ArrayList<ClipItemRecord>()

        filtered.forEach { item ->
            when {
                isToday(item.timestampMs, now) -> today += item
                isYesterday(item.timestampMs, now) -> yesterday += item
                isThisWeek(item.timestampMs, now) -> thisWeek += item
                else -> earlier += item
            }
        }

        ClipboardFeedGroups(
            all = filtered,
            today = today,
            yesterday = yesterday,
            thisWeek = thisWeek,
            earlier = earlier,
        )
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = c.bgBase,
            contentWindowInsets = WindowInsets(0.dp),
        ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(pullToRefreshState.nestedScrollConnection),
            ) {
                AnimatedContent(
                    targetState = groupedItems.all.isEmpty() to layoutStyle,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { translationY = pullToRefreshState.verticalOffset },
                    transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                    label = "clipboard results",
                ) { (isEmpty, selectedLayout) ->
                    if (!isEmpty) {
                        if (selectedLayout == ClipLayoutStyle.GALLERY) {
                            GalleryClipGrid(
                                groups = groupedItems,
                                onOpen = { previewRecord = it },
                                modifier = Modifier.fillMaxSize(),
                                state = galleryState,
                                topPadding = headerHeight + 8.dp,
                            )
                        } else LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            state = listState,
                            contentPadding = PaddingValues(top = headerHeight, bottom = 24.dp),
                        ) {
                            val openRecord: (ClipItemRecord) -> Unit = { previewRecord = it }
                            val animateRemoteInsertion = uiState.remoteInsertionId != null &&
                                groupedItems.all.any { it.messageId == uiState.remoteInsertionId }
                            feedSection("Today", groupedItems.today, openRecord, animateRemoteInsertion)
                            feedSection("Yesterday", groupedItems.yesterday, openRecord, animateRemoteInsertion)
                            feedSection("This Week", groupedItems.thisWeek, openRecord, animateRemoteInsertion)
                            feedSection("Earlier", groupedItems.earlier, openRecord, animateRemoteInsertion)
                        }
                    } else {
                        val isSearchEmpty = searchQuery.isNotBlank()
                        val isSavedEmpty = savedTab
                        val filterName = selectedFilter?.title.orEmpty()
                        val isDefaultEmpty = !isSearchEmpty && selectedFilter == null && !isSavedEmpty
                        AirclipEmptyState(
                            iconRes = if (isSavedEmpty) {
                                R.drawable.ic_nav_bookmark_stroke
                            } else {
                                R.drawable.ic_empty_clipboard
                            },
                            badgeIconRes = if (isDefaultEmpty) R.drawable.ic_nav_devices_sync_stroke else null,
                            title = when {
                                isSearchEmpty -> "No matches"
                                selectedFilter != null -> "No ${filterName.lowercase()} clips yet"
                                isSavedEmpty -> "Nothing saved yet"
                                else -> "Nothing copied yet"
                            },
                            message = when {
                                isSearchEmpty -> "Try another search, or clear the search and type filter."
                                selectedFilter != null -> "Clips matching this type will appear here."
                                isSavedEmpty -> "Save a clip to keep it here."
                                else -> "Copy on this Mac or a connected device to get started."
                            },
                            actionTitle = if (isSearchEmpty) "Clear search and type filter" else null,
                            onAction = if (isSearchEmpty) {
                                {
                                    searchQuery = ""
                                    selectedFilter = null
                                }
                            } else null,
                            modifier = Modifier.padding(top = headerHeight),
                        )
                    }
                }
                if (pullToRefreshState.progress > 0f || pullToRefreshState.isRefreshing) {
                    AirclipPullToRefreshIndicator(
                        state = pullToRefreshState,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = headerHeight),
                    )
                }
            }
            HomePageHeader(
                syncMode = uiState.syncMode,
                onSearchOpen = {
                    searchQuery = ""
                    selectedFilter = null
                    filtersVisible = true
                    searchExpanded = true
                },
                onCaptureClipboard = { viewModel.onCaptureClipboard() },
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
        }

        AnimatedVisibility(
            visible = searchExpanded,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(tween(220, easing = AddMenuEaseOut)) +
                slideInVertically(tween(240, easing = AddMenuEaseOut)) { it / 24 },
            exit = fadeOut(tween(170, easing = AddMenuEaseOut)) +
                slideOutVertically(tween(190, easing = AddMenuEaseOut)) { it / 24 },
        ) {
            SearchScreen(
                query = searchQuery,
                onQueryChange = {
                    searchQuery = it
                    filtersVisible = it.isBlank() && selectedFilter == null
                },
                selectedFilter = selectedFilter,
                onFilterSelected = {
                    selectedFilter = it
                    filtersVisible = false
                },
                filtersVisible = filtersVisible,
                onFiltersVisibleChange = { filtersVisible = !filtersVisible },
                onClear = {
                    searchQuery = ""
                    selectedFilter = null
                    filtersVisible = true
                },
                onClose = {
                    searchExpanded = false
                },
                groups = groupedItems,
                layoutStyle = layoutStyle,
                onOpenRecord = { previewRecord = it },
            )
        }

        if (previewRecord != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
                    .background(Color.Black.copy(alpha = 0.40f)),
            )
        }
    }

    previewRecord?.let { record ->
        ClipPreviewSheet(
            record = record,
            onDismiss = { previewRecord = null },
            onCopy = {
                viewModel.onHistoryItemCopyStarted(record)
                copyRecordToClipboard(context, record)
            },
            onFileAction = {
                if (SyncEngine.availableFile(record) != null) openRecordFile(context, record)
                else SyncEngine.downloadFile(record)
            },
            onOpenLink = { openRecordLink(context, record) },
            onSave = {
                viewModel.onToggleSaved(record)
                previewRecord = record.copy(isSaved = !record.isSaved)
            },
            onDelete = {
                previewRecord = null
                viewModel.onDeleteClip(record) {
                    alertHostState.show(
                        message = "Deleted",
                        actionLabel = "Undo",
                        action = { viewModel.onUndoDeleteClip(record) },
                    )
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AirclipPullToRefreshIndicator(
    state: PullToRefreshState,
    modifier: Modifier = Modifier,
) {
    val c = LocalAirclipColors.current
    val indicatorSize = 28.dp
    val indicatorSizePx = with(LocalDensity.current) { indicatorSize.toPx() }

    if (state.isRefreshing) {
        CircularProgressIndicator(
            modifier = modifier
                .size(indicatorSize)
                .graphicsLayer { translationY = state.verticalOffset - indicatorSizePx },
            color = c.accent,
            strokeWidth = 2.dp,
            trackColor = Color.Transparent,
        )
    } else {
        CircularProgressIndicator(
            progress = { state.progress.coerceIn(0f, 1f) },
            modifier = modifier
                .size(indicatorSize)
                .graphicsLayer { translationY = state.verticalOffset - indicatorSizePx },
            color = c.accent,
            strokeWidth = 2.dp,
            trackColor = Color.Transparent,
        )
    }
}

@Composable
private fun HomePageHeader(
    syncMode: SyncMode,
    onSearchOpen: () -> Unit,
    onCaptureClipboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalAirclipColors.current
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .airclipHeaderFade(c.bgBase)
            .padding(top = statusBarTop),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 20.dp)
                .height(40.dp),
        ) {
            Text(
                "Airclip",
                fontSize = 28.sp,
                lineHeight = 32.sp,
                fontFamily = BearyFontFamily,
                fontWeight = FontWeight.Normal,
                color = c.textPrimary,
                letterSpacing = (-0.6).sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = 20.dp)
                    .height(32.dp)
                    .semantics { heading() },
            )

            if (syncMode == SyncMode.MANUAL_ONLY) {
                IconButton(
                    onClick = onCaptureClipboard,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                    .padding(end = 64.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_settings_database_sync),
                        contentDescription = "Sync clipboard",
                        tint = c.textSecondary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 16.dp)
                    .size(40.dp),
            ) {
                HomeSearchPrompt(onOpen = onSearchOpen)
            }
        }
    }
}

@Composable
private fun HomeSearchPrompt(
    onOpen: () -> Unit,
) {
    val c = LocalAirclipColors.current
    IconButton(onClick = onOpen, modifier = Modifier.fillMaxSize()) {
        Icon(
            painter = painterResource(R.drawable.ic_home_search),
            contentDescription = "Search clipboard",
            tint = c.textPrimary,
            modifier = Modifier.size(24.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.feedSection(
    title: String,
    records: List<ClipItemRecord>,
    onOpen: (ClipItemRecord) -> Unit,
    animateRemoteInsertion: Boolean,
) {
    if (records.isEmpty()) return

    stickyHeader { FeedSectionHeader(title) }
    itemsIndexed(records, key = { _, it -> it.messageId }) { _, record ->
        FeedClipItem(
            record = record,
            onOpen = { onOpen(record) },
            onLongPress = { onOpen(record) },
            modifier = if (animateRemoteInsertion) {
                Modifier.animateItemPlacement(spring(dampingRatio = 0.82f))
            } else Modifier,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryClipGrid(
    groups: ClipboardFeedGroups,
    onOpen: (ClipItemRecord) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
    topPadding: Dp = 8.dp,
) {
    // The reference is 194 dp wide on a 414 dp screen. Two columns shrink on
    // narrower phones; wider screens gain columns instead of oversized cards.
    BoxWithConstraints(modifier) {
        val columns = (((maxWidth.value - 16f) / 202f) + 0.5f).toInt().coerceAtLeast(2)
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(columns),
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 8.dp, top = topPadding, end = 8.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalItemSpacing = 16.dp,
        ) {
            groups.all.forEach { record ->
                item(key = record.messageId) {
                    GalleryClipCard(record, onOpen = { onOpen(record) })
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryClipCard(record: ClipItemRecord, onOpen: () -> Unit) {
    val c = LocalAirclipColors.current
    val kind = recordKind(record)
    val accent = GalleryCardColors.forClip(record.messageId, c.isDark)
    val timeStr = remember(record.timestampMs) { formatTime(record.timestampMs) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val alpha by animateFloatAsState(if (isPressed) 0.7f else 1f, tween(100), label = "Gallery card press")

    Column(
        Modifier.fillMaxWidth()
            .graphicsLayer { this.alpha = alpha }
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClickLabel = "Preview clipboard item",
                onLongClickLabel = "Show clipboard item actions",
                onClick = onOpen,
                onLongClick = onOpen,
            ),
    ) {
        when (kind) {
            ClipKind.TEXT, ClipKind.EMAIL -> GalleryTextBody(record.displayText, accent)
            ClipKind.URL -> GalleryLinkBody(record, accent)
            ClipKind.IMAGE -> GalleryImageBody(record)
            ClipKind.FILE -> GalleryFileBody(record, onOpen)
            ClipKind.COLOR -> GalleryColorBody(record)
        }
        GalleryCardMeta(timeStr, onOpen)
    }
}

@Composable
private fun GalleryTextBody(text: String, background: Color) {
    val c = LocalAirclipColors.current
    Box(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            color = c.textPrimary,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            maxLines = 10,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GalleryCardMeta(time: String, onOpen: () -> Unit) {
    val c = LocalAirclipColors.current
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, start = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(time, color = c.textSecondary, fontSize = 13.sp, lineHeight = 16.sp,
            maxLines = 1, modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onOpen),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_gallery_more),
                contentDescription = "More actions",
                tint = c.textSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun GalleryLinkBody(record: ClipItemRecord, background: Color) {
    val c = LocalAirclipColors.current
    val preview = rememberLinkPreview(record)
    val painter = rememberAsyncImagePainter(
        ImageRequest.Builder(LocalContext.current).data(preview.imageUrl).size(512).build(),
    )
    val hasImage = preview.imageUrl != null && painter.state is AsyncImagePainter.State.Success

    if (hasImage) {
        Image(
            painter = painter,
            contentDescription = "Preview image from ${preview.site}",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(194f / 143f)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, c.borderSubtle, RoundedCornerShape(12.dp)),
        )
        Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp)) {
            Text(preview.title, color = c.textPrimary, fontSize = 13.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            GalleryUrlText(preview.url, maxLines = 1)
        }
    } else {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(background)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(preview.title, color = c.textPrimary, fontSize = 16.sp, lineHeight = 24.sp,
                maxLines = 4, overflow = TextOverflow.Ellipsis)
            GalleryUrlText(preview.url, maxLines = 3)
        }
    }
}

@Composable
private fun GalleryUrlText(url: String, maxLines: Int) {
    Text(url, color = LocalAirclipColors.current.accent, fontSize = 13.sp,
        lineHeight = 18.sp, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
}

@Composable
private fun GalleryImageBody(record: ClipItemRecord) {
    val bitmap = rememberPreviewBitmap(record)
    GalleryBitmapOrPlaceholder(
        bitmap = bitmap,
        placeholder = R.drawable.file_icon_document,
        background = fileIconAccentColor("image.png", "image/png").copy(alpha = 0.08f),
    )
}

@Composable
private fun GalleryBitmapOrPlaceholder(
    bitmap: Bitmap?,
    @DrawableRes placeholder: Int,
    background: Color,
    aspectOverride: Float? = null,
    showPreviewBorder: Boolean = bitmap != null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    val ratio = aspectOverride ?: bitmap?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: 1f
    val c = LocalAirclipColors.current
    Box(
        Modifier.fillMaxWidth().aspectRatio(ratio)
            .clip(RoundedCornerShape(12.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), contentDescription = null,
                modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        } else {
            Image(painterResource(placeholder), contentDescription = null, modifier = Modifier.size(48.dp))
        }
        overlay?.invoke(this)
        if (showPreviewBorder) {
            Box(Modifier.matchParentSize().border(1.dp, c.borderSubtle, RoundedCornerShape(12.dp)))
        }
    }
}

@Composable
private fun GalleryColorBody(record: ClipItemRecord) {
    val c = LocalAirclipColors.current
    val color = parseClipboardColor(record.displayText)?.let(::Color)
        ?: GalleryCardColors.forClip(record.messageId, c.isDark)
    val visibleColor = color.compositeOver(c.bgBase)
    val codeColor = if (visibleColor.luminance() > 0.179f) Color.Black else Color.White
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(color)
            .border(1.dp, c.borderSubtle, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            record.displayText.trim(),
            color = codeColor,
            fontSize = 20.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun GalleryFileBody(record: ClipItemRecord, onOpen: () -> Unit) {
    val metadata = record.file ?: return
    val thumbnail = rememberFileThumbnailBitmap(record)
    val transfers by SyncEngine.fileTransfers.collectAsState()
    val transfer = transfers[metadata.id]
    val availableFile = remember(record, transfer) { SyncEngine.availableFile(record) }
    val video = isVideoFile(metadata.name, metadata.mimeType)
    val mayAutoPlay = video && availableFile != null &&
        (metadata.durationMs?.let { it < 10_000L } == true || metadata.size <= FILE_AUTO_DOWNLOAD_MAX_BYTES)
    val fileBackground = fileIconAccentColor(metadata.name, metadata.mimeType).copy(alpha = 0.08f)
    var playbackFailed by remember(record.messageId) { mutableStateOf(false) }
    val hasPreview = thumbnail != null || (mayAutoPlay && !playbackFailed)
    val ratio = if (hasPreview && metadata.width != null && metadata.height != null && metadata.height > 0) {
        metadata.width.toFloat() / metadata.height
    } else if (hasPreview && video && thumbnail == null) 16f / 9f else null

    GalleryBitmapOrPlaceholder(
        bitmap = thumbnail.takeIf { hasPreview },
        placeholder = fileIconResource(metadata.name, metadata.mimeType),
        background = fileBackground,
        aspectOverride = ratio,
        showPreviewBorder = hasPreview,
    ) {
        if (mayAutoPlay && !playbackFailed && availableFile != null) {
            GalleryAutoPlayingVideo(availableFile, onError = { playbackFailed = true })
            Box(Modifier.matchParentSize().clickable(onClick = onOpen))
        } else if (video && thumbnail != null) {
            val downloaded = availableFile != null
            Box(
                Modifier.matchParentSize()
                    .background(Color.Black.copy(alpha = if (downloaded) 0.12f else 0.28f)),
                contentAlignment = Alignment.Center,
            ) {
                if (transfer?.phase == "downloading") {
                    CircularProgressIndicator(
                        modifier = Modifier.size(32.dp), color = Color.White,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.42f))
                            .clickable {
                                if (downloaded) onOpen() else SyncEngine.downloadFile(record)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(if (downloaded) R.drawable.ic_file_play else R.drawable.ic_file_download),
                            contentDescription = if (downloaded) "Play video" else "Download video",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.GalleryAutoPlayingVideo(file: File, onError: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val videoView = remember(file.absolutePath) {
        VideoView(context).apply {
            setVideoURI(Uri.fromFile(file))
            setOnPreparedListener { player ->
                player.isLooping = true
                player.setVolume(0f, 0f)
                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) start()
            }
            setOnErrorListener { _, _, _ -> onError(); true }
        }
    }
    AndroidView(factory = { videoView }, modifier = Modifier.matchParentSize())
    DisposableEffect(videoView, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> videoView.pause()
                Lifecycle.Event.ON_START -> videoView.start()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            videoView.stopPlayback()
        }
    }
}

// ── Section header ────────────────────────────────────────────────────────────

@Composable
private fun FeedSectionHeader(title: String) {
    val c = LocalAirclipColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.bgBase),
    ) {
        Text(
            title,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            fontFamily = BearyFontFamily,
            fontWeight = FontWeight.Normal,
            color = c.textSecondary,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
        )
        HorizontalDivider(thickness = 1.dp, color = c.borderSubtle)
    }
}

// ── Search bar — pill style ───────────────────────────────────────────────────

@Composable
private fun SearchScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    selectedFilter: SearchFilterType?,
    onFilterSelected: (SearchFilterType) -> Unit,
    filtersVisible: Boolean,
    onFiltersVisibleChange: () -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
    groups: ClipboardFeedGroups,
    layoutStyle: ClipLayoutStyle,
    onOpenRecord: (ClipItemRecord) -> Unit,
) {
    val c = LocalAirclipColors.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val resultsListState = rememberLazyListState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bgBase)
            .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 16.dp),
    ) {
        FeedSearchBar(
            value = query,
            onValueChange = onQueryChange,
            selectedFilter = selectedFilter,
            onClose = { keyboard?.hide(); onClose() },
            onFilter = {
                keyboard?.hide()
                focusManager.clearFocus()
                onFiltersVisibleChange()
            },
            onClear = {
                if (query.isNotEmpty() || selectedFilter != null) onClear()
                else { keyboard?.hide(); onClose() }
            },
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        AnimatedContent(
            targetState = filtersVisible,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = {
                fadeIn(tween(180, easing = AddMenuEaseOut)) togetherWith
                    fadeOut(tween(120, easing = AddMenuEaseOut))
            },
            label = "Search filters and results",
        ) { showFilters ->
            if (showFilters) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                ) {
                    SearchFilterType.entries.forEach { filter ->
                        item(key = filter.name) {
                            Surface(
                                onClick = {
                                    onFilterSelected(filter)
                                    keyboard?.hide()
                                    focusManager.clearFocus()
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selectedFilter == filter) c.activeFill else Color.Transparent,
                                contentColor = c.textPrimary,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    Icon(painterResource(filter.iconRes), contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
                                    Text(filter.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                    Icon(Icons.Outlined.NorthWest, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            } else if (groups.all.isNotEmpty()) {
                if (layoutStyle == ClipLayoutStyle.GALLERY) GalleryClipGrid(
                    groups = groups,
                    onOpen = onOpenRecord,
                    modifier = Modifier.fillMaxSize(),
                ) else LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = resultsListState,
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    feedSection("Today", groups.today, onOpenRecord, false)
                    feedSection("Yesterday", groups.yesterday, onOpenRecord, false)
                    feedSection("This Week", groups.thisWeek, onOpenRecord, false)
                    feedSection("Earlier", groups.earlier, onOpenRecord, false)
                }
            } else {
                AirclipEmptyState(
                    iconRes = R.drawable.ic_empty_clipboard,
                    title = "No matches",
                    message = "Try another search or choose a different type.",
                    actionTitle = "Clear search and filter",
                    onAction = onClear,
                )
            }
        }
    }
}

@Composable
private fun FeedSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    selectedFilter: SearchFilterType?,
    onClose: () -> Unit,
    onFilter: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalAirclipColors.current
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(c.bgElevated)
            .border(1.dp, c.borderSubtle, RoundedCornerShape(28.dp))
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
            Icon(
                Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "Close search",
                tint = c.textSecondary,
                modifier = Modifier.size(24.dp),
            )
        }

        if (selectedFilter != null) {
            Surface(
                onClick = onFilter,
                shape = CircleShape,
                color = c.textPrimary,
                contentColor = c.bgBase,
            ) {
                Text(
                    selectedFilter.title,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
        }

        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = c.textPrimary,
                fontSize = 16.sp,
                letterSpacing = 0.15.sp,
            ),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .fillMaxHeight(),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            "Search clips",
                            color = c.textTertiary,
                            fontSize = 16.sp,
                            letterSpacing = 0.15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
        )

        IconButton(onClick = onClear, modifier = Modifier.size(48.dp)) {
            Icon(
                Icons.Outlined.Close,
                contentDescription = if (value.isNotEmpty() || selectedFilter != null) "Clear search and filter" else "Close search",
                tint = c.textSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

// ── Feed item dispatcher ──────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FeedClipItem(
    record: ClipItemRecord,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val kind = recordKind(record)
    val timeStr = remember(record.timestampMs) { formatTime(record.timestampMs) }

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val alpha by animateFloatAsState(
        targetValue = if (isPressed) 0.6f else 1f,
        animationSpec = tween(100),
        label = "ItemAlpha",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { this.alpha = alpha }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClickLabel = "Preview clipboard item",
                onLongClickLabel = "Show clipboard item actions",
                onClick = onOpen,
                onLongClick = onLongPress,
            )
            .padding(horizontal = 24.dp),
    ) {
        when (kind) {
            ClipKind.TEXT  -> TextFeedItem(record, timeStr)
            ClipKind.URL   -> UrlFeedItem(record, timeStr)
            ClipKind.IMAGE -> ImageFeedItem(record, timeStr)
            ClipKind.FILE -> FileFeedItem(record, timeStr)
            ClipKind.COLOR -> ColorFeedItem(record, timeStr)
            ClipKind.EMAIL -> TextFeedItem(record, timeStr)
        }
    }
}

@Composable
private fun FileFeedItem(record: ClipItemRecord, timeStr: String) {
    val c = LocalAirclipColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileVisual(
            record,
            28.dp,
            showBorder = true,
            backgroundOpacity = 0.07f,
            iconSize = 20.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            MiddleEllipsizedText(
                text = record.file?.name ?: record.displayText,
                style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Normal, color = c.textPrimary),
                maxLines = 1,
            )
            Spacer(Modifier.height(4.dp))
            Text("${record.file?.size?.let(::formatFileSize) ?: "File"} · $timeStr",
                fontSize = 13.sp, color = c.textSecondary)
        }
    }
    HorizontalDivider(thickness = 1.dp, color = c.borderSubtle)
}

@Composable
private fun FileVisual(
    record: ClipItemRecord,
    size: Dp,
    previewSurface: Boolean = false,
    showBorder: Boolean = true,
    backgroundOpacity: Float = 0.05f,
    iconSize: Dp = size * 0.86f,
    modifier: Modifier = Modifier,
    fillThumbnail: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val c = LocalAirclipColors.current
    val decodedBitmap = rememberFileThumbnailBitmap(record)
    if (decodedBitmap != null && (fillThumbnail || size > 28.dp || record.file?.let { isImageFile(it.name, it.mimeType) } == true)) {
        Image(decodedBitmap.asImageBitmap(), contentDescription = null,
            modifier = (if (fillThumbnail) modifier.fillMaxSize() else Modifier.size(size))
                .clip(RoundedCornerShape(6.dp))
                .then(
                    if (previewSurface && !fillThumbnail && c.isDark) {
                        Modifier.border(1.dp, darkPreviewBorder, RoundedCornerShape(6.dp))
                    } else Modifier,
                ),
            contentScale = contentScale)
    } else {
        val name = record.file?.name.orEmpty()
        val mimeType = record.file?.mimeType.orEmpty()
        val shape = RoundedCornerShape(6.dp)
        Box(
            modifier = Modifier
                .size(size)
                .clip(shape)
                .background(
                    if (previewSurface && c.isDark) darkPreviewFill
                    else fileIconAccentColor(name, mimeType).copy(alpha = backgroundOpacity),
                )
                .then(
                    if (showBorder) Modifier.border(
                        1.dp,
                        if (previewSurface && c.isDark) darkPreviewBorder else c.borderDefault,
                        shape,
                    ) else Modifier,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (record.file?.let { isImageFile(it.name, it.mimeType) } == true) {
                Icon(Icons.Outlined.Image, contentDescription = "Image file",
                    tint = fileIconAccentColor(name, mimeType), modifier = Modifier.size(iconSize))
            } else {
                Image(painterResource(fileIconResource(name, mimeType)),
                    contentDescription = null, modifier = Modifier.size(iconSize))
            }
        }
    }
}

@Composable
private fun rememberFileThumbnailBitmap(record: ClipItemRecord): Bitmap? {
    val thumbnailBase64 = record.file?.thumbnailBase64
    val thumbnailKey = record.file?.id
    val thumbnailSize = thumbnailBase64?.length
    return produceState(
        initialValue = thumbnailKey?.let(FileThumbnailCache::get),
        key1 = thumbnailKey,
        key2 = thumbnailSize,
    ) {
        val key = thumbnailKey
        val encoded = thumbnailBase64
        if (value == null && key != null && !encoded.isNullOrEmpty()) {
            value = withContext(Dispatchers.Default) {
                FileThumbnailCache.get(key) ?: runCatching {
                    val bytes = Base64.decode(encoded, Base64.NO_WRAP)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()?.also { FileThumbnailCache.put(key, it) }
            }
        }
    }.value
}

private fun fileIconAccentColor(name: String, mimeType: String): Color = when (fileIconResource(name, mimeType)) {
    R.drawable.file_icon_pdf -> Color(0xFFDC0C11)
    R.drawable.file_icon_presentation -> Color(0xFFFC6F40)
    R.drawable.file_icon_windows_installer, R.drawable.file_icon_apple_installer -> Color(0xFF33A1FE)
    R.drawable.file_icon_android_installer -> Color(0xFF50DA8C)
    R.drawable.file_icon_zip -> Color(0xFFFFBA02)
    R.drawable.file_icon_rar -> Color(0xFFA79455)
    R.drawable.file_icon_audio, R.drawable.file_icon_video -> Color(0xFFED144E)
    R.drawable.file_icon_code -> Color(0xFFDF53E3)
    else -> Color(0xFF33A1FE)
}

@DrawableRes
private fun fileIconResource(name: String, mimeType: String): Int {
    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (extension) {
        "pdf" -> R.drawable.file_icon_pdf
        "ppt", "pptx", "key" -> R.drawable.file_icon_presentation
        "exe", "msi", "msix" -> R.drawable.file_icon_windows_installer
        "dmg", "ipa", "pkg", "app" -> R.drawable.file_icon_apple_installer
        "apk", "aab" -> R.drawable.file_icon_android_installer
        "zip", "7z", "tar", "gz", "bz2" -> R.drawable.file_icon_zip
        "rar" -> R.drawable.file_icon_rar
        "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "aiff" -> R.drawable.file_icon_audio
        "mp4", "m4v", "mov", "mkv", "avi", "webm", "wmv" -> R.drawable.file_icon_video
        "html", "htm", "css", "js", "ts", "jsx", "tsx", "json", "xml", "py", "swift", "kt", "java", "c", "cpp", "h", "rs", "go", "sh", "sql" -> R.drawable.file_icon_code
        else -> when {
            mimeType == "application/pdf" -> R.drawable.file_icon_pdf
            mimeType.startsWith("audio/") -> R.drawable.file_icon_audio
            mimeType.startsWith("video/") -> R.drawable.file_icon_video
            mimeType.startsWith("text/") && extension != "txt" -> R.drawable.file_icon_code
            else -> R.drawable.file_icon_document
        }
    }
}

private fun isImageFile(name: String, mimeType: String): Boolean =
    mimeType.startsWith("image/") || name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf(
        "png", "jpg", "jpeg", "gif", "webp", "heic", "heif", "bmp", "tif", "tiff",
    )

private fun isVideoFile(name: String, mimeType: String): Boolean =
    mimeType.startsWith("video/") || name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf(
        "mp4", "m4v", "mov", "mkv", "avi", "webm", "wmv",
    )

private fun isAudioFile(name: String, mimeType: String): Boolean =
    mimeType.startsWith("audio/") || name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf(
        "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "aiff",
    )

private fun isPlayableFile(name: String, mimeType: String): Boolean {
    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return mimeType.startsWith("audio/") || mimeType.startsWith("video/") ||
        extension in setOf(
            "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "aiff",
            "mp4", "m4v", "mov", "mkv", "avi", "webm", "wmv",
        )
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.US, "%.1f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000 -> String.format(Locale.US, "%.1f KB", bytes / 1_000.0)
    else -> "$bytes B"
}

// ── Item type layouts ─────────────────────────────────────────────────────────

@Composable
private fun TextFeedItem(record: ClipItemRecord, timeStr: String) {
    val c = LocalAirclipColors.current
    Column {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = 20.dp),
        ) {
            FeedTypeBadge(R.drawable.ic_clip_type_text, c.green)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.displayText,
                    style = TextStyle(fontSize = 18.sp, lineHeight = 27.sp, letterSpacing = 0.15.sp, fontWeight = FontWeight.Normal, color = c.textPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                ItemMeta(timeStr)
            }
        }
        HorizontalDivider(thickness = 1.dp, color = c.borderSubtle)
    }
}

@Composable
private fun FeedTypeBadge(@DrawableRes iconRes: Int, tint: Color) {
    val c = LocalAirclipColors.current
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(shape)
            .background(tint.copy(alpha = 0.12f))
            .border(0.5.dp, c.borderDefault, shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

private data class LinkPreviewData(val url: String, val title: String, val site: String, val imageUrl: String?)

@Composable
private fun rememberLinkPreview(record: ClipItemRecord): LinkPreviewData {
    val lines = remember(record.displayText) { record.displayText.lines().map(String::trim).filter(String::isNotBlank) }
    val url = remember(lines, record.displayText) {
        UrlMetadataLoader.urlsIn(record.displayText).firstOrNull()
            ?: normalizedWebUrl(record.displayText)
            ?: record.displayText
    }
    val fallbackTitle = remember(lines, url) {
        lines.firstOrNull { it != url } ?: url.removePrefix("https://").removePrefix("http://")
    }
    val metadata by produceState<UrlMetadata?>(initialValue = null, key1 = url) {
        value = UrlMetadataLoader.load(url)
    }
    return LinkPreviewData(
        url = url,
        title = metadata?.title ?: fallbackTitle,
        site = metadata?.site?.takeIf(String::isNotBlank) ?: Uri.parse(url).host?.removePrefix("www.") ?: url,
        imageUrl = metadata?.imageUrl,
    )
}

@Composable
private fun rememberEmbeddedLinkPreview(text: String): LinkPreviewData? {
    return produceState<LinkPreviewData?>(initialValue = null, key1 = text) {
        val (url, metadata) = UrlMetadataLoader.firstPreviewWithImage(text) ?: return@produceState
        value = LinkPreviewData(url, metadata.title, metadata.site, metadata.imageUrl)
    }.value
}

@Composable
private fun LinkPreviewImage(
    preview: LinkPreviewData,
    modifier: Modifier = Modifier,
    bottomSpacing: androidx.compose.ui.unit.Dp = 16.dp,
) {
    val c = LocalAirclipColors.current
    val shape = RoundedCornerShape(12.dp)
    val painter = rememberAsyncImagePainter(
        model = ImageRequest.Builder(LocalContext.current)
            .data(preview.imageUrl).size(1200).build(),
    )
    val drawable = (painter.state as? AsyncImagePainter.State.Success)?.result?.drawable
    val ready = drawable != null && drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0
    AnimatedVisibility(
        visible = ready,
        enter = expandVertically(animationSpec = tween(240, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f))) + fadeIn(tween(180)),
        exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
        modifier = modifier,
    ) {
        if (drawable != null) {
            Image(
                painter = painter,
                contentDescription = "Preview image from ${preview.site}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth()
                    .padding(bottom = bottomSpacing)
                    .aspectRatio(drawable.intrinsicWidth.toFloat() / drawable.intrinsicHeight.coerceAtLeast(1))
                    .clip(shape)
                    .background(if (c.isDark) darkPreviewFill else Color(0xFFF5F5F5))
                    .border(1.dp, if (c.isDark) darkPreviewBorder else Color.Transparent, shape),
            )
        }
    }
}

@Composable
private fun LinkPreview(preview: LinkPreviewData, modifier: Modifier = Modifier) {
    val c = LocalAirclipColors.current

    Column(modifier = modifier) {
        if (preview.imageUrl != null) {
            LinkPreviewImage(preview, bottomSpacing = 20.dp)
        }
        Column {
            Text(
                preview.title,
                fontSize = 20.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Medium,
                color = c.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 20.dp),
            )
            Text(
                preview.site,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            Text(preview.url, fontSize = 13.sp, lineHeight = 18.sp, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LinkFeedVisual(preview: LinkPreviewData) {
    val imageUrl = preview.imageUrl
    if (imageUrl == null) {
        FeedTypeBadge(R.drawable.ic_clip_open_external, LocalAirclipColors.current.accent)
        return
    }

    val c = LocalAirclipColors.current
    val shape = RoundedCornerShape(10.dp)
    val painter = rememberAsyncImagePainter(
        model = ImageRequest.Builder(LocalContext.current)
            .data(imageUrl)
            .size(384)
            .build(),
    )
    val drawable = (painter.state as? AsyncImagePainter.State.Success)?.result?.drawable
    val ready = drawable != null && drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0

    if (ready) {
        Image(
            painter = painter,
            contentDescription = "Preview image from ${preview.site}",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(96.dp)
                .clip(shape)
                .background(if (c.isDark) darkPreviewFill else c.bgElevated)
                .border(1.dp, if (c.isDark) darkPreviewBorder else c.borderSubtle, shape),
        )
    } else {
        FeedTypeBadge(R.drawable.ic_clip_open_external, c.accent)
    }
}

@Composable
private fun UrlFeedItem(record: ClipItemRecord, timeStr: String) {
    val preview = rememberLinkPreview(record)
    val c = LocalAirclipColors.current
    Column {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = 20.dp),
        ) {
            LinkFeedVisual(preview)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MiddleEllipsizedText(
                    text = preview.title,
                    style = TextStyle(
                        fontSize = 18.sp,
                        lineHeight = 27.sp,
                        letterSpacing = 0.15.sp,
                        fontWeight = FontWeight.Normal,
                        color = c.textPrimary,
                    ),
                    maxLines = 1,
                )
                Text(
                    preview.url,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ItemMeta(timeStr)
            }
        }
        HorizontalDivider(thickness = 1.dp, color = c.borderSubtle)
    }
}

@Composable
private fun ImageFeedItem(record: ClipItemRecord, timeStr: String) {
    val c = LocalAirclipColors.current
    val bitmap = rememberPreviewBitmap(record)
    val name = imageDisplayName(record.displayText)
    Column {
        Column(Modifier.padding(vertical = 20.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ImagePreviewBox(bitmap = bitmap, modifier = Modifier.size(96.dp))
                Column(
                    modifier = Modifier.weight(1f).align(Alignment.CenterVertically),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MiddleEllipsizedText(
                        text = name,
                        style = TextStyle(fontSize = 18.sp, lineHeight = 27.sp, fontWeight = FontWeight.Normal, color = c.textPrimary),
                        maxLines = 1,
                    )
                    ItemMeta(timeStr)
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = c.borderSubtle)
    }
}

@Composable
private fun rememberPreviewBitmap(record: ClipItemRecord): Bitmap? {
    if (record.imageDataBase64 == null && record.imageFileName == null) return null
    val context = LocalContext.current.applicationContext
    val imageDataLength = record.imageDataBase64?.length
    val cacheKey = remember(record.messageId, imageDataLength, record.imageFileName) {
        "${record.messageId}:${imageDataLength ?: record.imageFileName.orEmpty()}"
    }
    return produceState(
        initialValue = ImagePreviewCache.get(cacheKey),
        key1 = cacheKey,
        key2 = imageDataLength,
    ) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.Default) {
            ImageClipboard.decode(context, record)?.also { bitmap ->
                ImagePreviewCache.put(cacheKey, bitmap)
            }
        }
    }.value
}

@Composable
private fun ImagePreviewBox(
    bitmap: Bitmap?,
    contentScale: ContentScale = ContentScale.Crop,
    modifier: Modifier = Modifier,
) {
    val c = LocalAirclipColors.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val aspectRatio = bitmap?.let { it.width.toFloat() / it.height.coerceAtLeast(1) }
        val stageHeight = if (aspectRatio == null || aspectRatio < 1f) 360.dp else maxWidth / aspectRatio
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(stageHeight)
                .clip(RoundedCornerShape(10.dp))
                .background(if (c.isDark) darkPreviewFill else c.bgElevated)
                .border(1.dp, if (c.isDark) darkPreviewBorder else c.borderSubtle, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                androidx.compose.foundation.Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = contentScale,
                    modifier = Modifier.matchParentSize(),
                )
            } else {
                Icon(
                    Icons.Outlined.Image,
                    contentDescription = null,
                    tint = c.textTertiary,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

@Composable
private fun ColorFeedItem(record: ClipItemRecord, timeStr: String) {
    val c = LocalAirclipColors.current
    val parsedColor = parseClipboardColor(record.displayText)?.let(::Color) ?: Color(0xFF808080)

    Column {
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(color = parsedColor)
                    .border(0.5.dp, c.borderSubtle, RoundedCornerShape(12.dp)),
            )
            Column(modifier = Modifier.weight(1f).heightIn(min = 80.dp), verticalArrangement = Arrangement.Center) {
                Text(
                    text = record.displayText,
                    style = TextStyle(
                        fontSize = 20.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.Normal,
                        color = c.textPrimary,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                ItemMeta(timeStr)
            }
        }
        HorizontalDivider(thickness = 1.dp, color = c.borderSubtle)
    }
}

// ── Meta row ──────────────────────────────────────────────────────────────────

@Composable
private fun ItemMeta(timeStr: String) {
    val c = LocalAirclipColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            timeStr,
            fontSize = 14.sp,
            lineHeight = 16.sp,
            color = c.textSecondary,
            maxLines = 1,
        )
    }
}

// ── Item preview ──────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClipPreviewSheet(
    record: ClipItemRecord,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onFileAction: () -> Unit,
    onOpenLink: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = LocalAirclipColors.current
    val kind = recordKind(record)
    val fileTransfers by SyncEngine.fileTransfers.collectAsState()
    val fileTransfer = record.file?.id?.let(fileTransfers::get)
    val fileAvailable = remember(record, fileTransfer) { SyncEngine.availableFile(record) != null }
    val playableFile = record.file?.let { isPlayableFile(it.name, it.mimeType) } == true
    val temporaryPreviewFile = remember(record, fileTransfer) { SyncEngine.availablePreviewFile(record) }
    val bitmap = if (kind == ClipKind.IMAGE) rememberPreviewBitmap(record) else null
    val previewContext = LocalContext.current.applicationContext
    val imageSizeBytes by produceState<Long?>(
        null,
        record.messageId,
        record.imageDataBase64?.length,
        record.imageFileName,
        record.file?.size,
    ) {
        value = withContext(Dispatchers.IO) { ImageClipboard.sizeBytes(previewContext, record) }
    }
    val linkPreview = if (kind == ClipKind.URL) rememberLinkPreview(record) else null
    val embeddedLinkPreview = if (kind == ClipKind.TEXT) rememberEmbeddedLinkPreview(record.displayText) else null
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var copied by remember(record.messageId) { mutableStateOf(false) }
    var copyFeedbackVersion by remember(record.messageId) { mutableIntStateOf(0) }
    val copyButtonColor by animateColorAsState(
        targetValue = if (copied) Color(0xFF246144) else c.textPrimary,
        animationSpec = tween(150),
        label = "copy button feedback",
    )
    val copyButtonContentColor by animateColorAsState(
        targetValue = if (copied) Color.White else c.bgBase,
        animationSpec = tween(150),
        label = "copy button content feedback",
    )
    val copyMorphProgress by animateFloatAsState(
        targetValue = if (copied) 1f else 0f,
        animationSpec = tween(180),
        label = "copy icon confirmation",
    )

    LaunchedEffect(copyFeedbackVersion) {
        if (copyFeedbackVersion == 0) return@LaunchedEffect
        delay(1_400)
        copied = false
    }

    DisposableEffect(record.messageId) {
        onDispose { SyncEngine.clearPreviewFile(record) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.sheetSurface,
        scrimColor = Color.Black.copy(alpha = 0.40f),
        tonalElevation = 0.dp,
        contentColor = c.textPrimary,
        dragHandle = { AirclipSheetHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 20.dp),
        ) {
            if (kind != ClipKind.FILE && kind != ClipKind.IMAGE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(sourceNameFor(record.fromDeviceId), fontSize = 14.sp, lineHeight = 20.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(16.dp))
                    Text(formatTime(record.timestampMs), fontSize = 14.sp, lineHeight = 20.sp, color = c.textSecondary)
                }
            }

            Spacer(Modifier.height(16.dp))

            Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
                .verticalScroll(rememberScrollState())) {
                when (kind) {
                    ClipKind.FILE -> {
                        val file = record.file
                        val fullWidthMediaPreview = file != null && temporaryPreviewFile != null &&
                            (isImageFile(file.name, file.mimeType) || isVideoFile(file.name, file.mimeType))
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(48.dp),
                        ) {
                            if (fullWidthMediaPreview) {
                                FileInlinePreview(record, temporaryPreviewFile!!)
                            } else {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .border(1.dp, c.borderDefault, RoundedCornerShape(14.dp))
                                        .padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    if (temporaryPreviewFile != null) {
                                        FileInlinePreview(record, temporaryPreviewFile)
                                    } else {
                                        if (file?.let { isVideoFile(it.name, it.mimeType) } == true) {
                                            VideoSnapshotPreview(record)
                                        } else {
                                            FileVisual(record, 104.dp)
                                        }
                                    }
                                    if (file == null || (!isImageFile(file.name, file.mimeType) && !isVideoFile(file.name, file.mimeType))) {
                                        Text(
                                            file?.name ?: record.displayText,
                                            fontSize = 18.sp,
                                            lineHeight = 24.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = c.textPrimary,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (fileTransfer?.phase == "downloading") {
                                        LinearProgressIndicator(
                                            progress = { fileTransfer.received.toFloat() / maxOf(fileTransfer.total, 1).toFloat() },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        Text(
                                            "${if (fileTransfer.temporaryPreview) "Preparing preview" else "Downloading"} ${fileTransfer.received * 100 / maxOf(fileTransfer.total, 1)}%",
                                            color = c.textSecondary,
                                        )
                                    }
                                    fileTransfer?.error?.let { Text(it, color = c.destructive) }
                                }
                            }

                            PreviewInformationTable(
                                rows = previewInformationRows(record, kind, bitmap, imageSizeBytes),
                                preserveNameSuffix = kind == ClipKind.FILE || kind == ClipKind.IMAGE,
                            )
                        }
                    }
                    ClipKind.URL -> linkPreview?.let { LinkPreview(it, Modifier.fillMaxWidth()) }
                    ClipKind.IMAGE -> Column(verticalArrangement = Arrangement.spacedBy(48.dp)) {
                        ImagePreviewBox(
                            bitmap = bitmap,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PreviewInformationTable(
                            rows = previewInformationRows(record, kind, bitmap, imageSizeBytes),
                            preserveNameSuffix = true,
                        )
                    }
                    ClipKind.COLOR -> {
                        val color = parseClipboardColor(record.displayText)?.let(::Color) ?: Color(0xFF808080)
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Box(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(12.dp)).background(color).border(0.5.dp, c.borderSubtle, RoundedCornerShape(12.dp)))
                            Text(record.displayText, fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium)
                            PreviewInformationTable(
                                rows = previewInformationRows(record, kind, bitmap, imageSizeBytes),
                                preserveNameSuffix = false,
                            )
                        }
                    }
                    else -> Column(verticalArrangement = Arrangement.spacedBy(48.dp)) {
                        SelectionContainer {
                            Column {
                                embeddedLinkPreview?.let {
                                    LinkPreviewImage(it)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 440.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (c.isDark) darkPreviewFill else Color(0xFFF5F5F5))
                                        .border(
                                            1.dp,
                                            if (c.isDark) darkPreviewBorder else Color.Transparent,
                                            RoundedCornerShape(12.dp),
                                        )
                                        .verticalScroll(rememberScrollState())
                                        .padding(16.dp),
                                ) {
                                    Text(record.displayText, fontSize = 18.sp, lineHeight = 28.sp, color = c.textPrimary)
                                }
                            }
                        }
                        PreviewInformationTable(
                            rows = previewInformationRows(record, kind, bitmap, imageSizeBytes),
                            preserveNameSuffix = false,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = {
                        if (kind == ClipKind.FILE) onFileAction() else {
                            onCopy()
                            copied = true
                            copyFeedbackVersion++
                        }
                    },
                    enabled = kind != ClipKind.FILE || fileTransfer?.phase != "downloading",
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = copyButtonColor,
                        contentColor = copyButtonContentColor,
                    ),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (kind == ClipKind.FILE) {
                            if (fileTransfer?.phase != "downloading") {
                                Icon(
                                    painter = painterResource(
                                        when {
                                            !fileAvailable -> R.drawable.ic_file_download
                                            playableFile -> R.drawable.ic_file_play
                                            else -> R.drawable.ic_file_open
                                        },
                                    ),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                when {
                                    fileTransfer?.phase == "downloading" -> "Downloading…"
                                    fileAvailable && playableFile -> "Play"
                                    fileAvailable -> "Open"
                                    else -> "Download"
                                },
                            )
                        } else {
                        CopyConfirmationIcon(
                            progress = copyMorphProgress,
                            tint = copyButtonContentColor,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Crossfade(targetState = copied, animationSpec = tween(150), label = "copy confirmation") { isCopied ->
                            Text(if (isCopied) "Copied" else "Copy")
                        }
                        }
                    }
                }
                if (kind == ClipKind.URL) {
                    PreviewResourceIconButton(
                        R.drawable.ic_clip_open_external,
                        "Visit link",
                        onOpenLink,
                        c.textSecondary,
                        iconSize = 22.dp,
                    )
                }
                if (kind != ClipKind.FILE) {
                    Crossfade(targetState = record.isSaved, animationSpec = tween(120), label = "preview save") { saved ->
                        PreviewResourceIconButton(
                            iconRes = if (saved) R.drawable.ic_clip_unsave else R.drawable.ic_clip_save,
                            description = if (saved) "Remove from saved" else "Save",
                            onClick = onSave,
                            tint = if (saved) c.accent else c.textSecondary,
                        )
                    }
                }
                PreviewResourceIconButton(R.drawable.ic_clip_delete, "Delete", onDelete, c.destructive)
            }
        }
    }
}

private fun imagePreviewName(record: ClipItemRecord): String =
    record.file?.name?.takeIf { it.isNotBlank() }
        ?: imageDisplayName(record.displayText)

private fun previewInformationRows(
    record: ClipItemRecord,
    kind: ClipKind,
    bitmap: Bitmap?,
    imageSizeBytes: Long?,
): List<Pair<String, String>> = buildList {
    val file = record.file
    when {
        file != null -> add("Name" to file.name)
        kind == ClipKind.IMAGE -> imagePreviewName(record)
            .takeUnless { it == "Image" }
            ?.let { add("Name" to it) }
        kind == ClipKind.FILE -> add("Name" to record.displayText)
    }
    add("Source" to sourceNameFor(record.fromDeviceId))
    record.sourceAppName?.takeIf { it.isNotBlank() }?.let { add("App" to it) }
    add("Type" to when {
        file != null && isImageFile(file.name, file.mimeType) -> "Image"
        kind == ClipKind.IMAGE -> "Image"
        kind == ClipKind.TEXT || kind == ClipKind.EMAIL -> "Text"
        kind == ClipKind.URL -> "Link"
        kind == ClipKind.COLOR -> "Color"
        else -> "File"
    })

    if (file != null) {
        add("Size" to formatFileSize(file.size))
        file.mimeType.takeIf { it.isNotBlank() }?.let { add("Format" to it) }
        file.width?.let { width -> file.height?.let { height -> add("Dimensions" to "$width × $height") } }
        file.durationMs?.let { add("Duration" to "${it / 1000}s") }
        file.artist?.let { add("Artist" to it) }
        file.album?.let { add("Album" to it) }
    } else if (kind == ClipKind.IMAGE) {
        bitmap?.let { add("Dimensions" to "${it.width} × ${it.height}") }
        imageSizeBytes?.let { add("Size" to formatFileSize(it)) }
    } else if (kind == ClipKind.TEXT || kind == ClipKind.EMAIL) {
        add("Characters" to userPerceivedCharacterCount(record.displayText).toString())
    } else if (kind == ClipKind.URL) {
        val url = record.displayText.trim()
        add("URL" to url)
        normalizedWebUrl(url)?.let { Uri.parse(it).host }
            ?.takeIf { it.isNotBlank() }?.let { add("Domain" to it) }
    } else if (kind == ClipKind.COLOR) {
        clipboardColorInformation(record.displayText).forEach { add(it) }
    }

    add("Copied" to formatTime(record.timestampMs))
}

private fun userPerceivedCharacterCount(text: String): Int {
    val iterator = android.icu.text.BreakIterator.getCharacterInstance(Locale.ROOT)
    iterator.setText(text)
    var count = 0
    var boundary = iterator.first()
    while (boundary != android.icu.text.BreakIterator.DONE) {
        boundary = iterator.next()
        if (boundary != android.icu.text.BreakIterator.DONE) count++
    }
    return count
}

internal fun clipboardColorInformation(text: String): List<Pair<String, String>> {
    val color = parseClipboardColor(text) ?: return emptyList()
    val alpha = (color ushr 24).toInt() and 0xFF
    val red = (color ushr 16).toInt() and 0xFF
    val green = (color ushr 8).toInt() and 0xFF
    val blue = color.toInt() and 0xFF
    val hex = if (alpha == 0xFF) "#%02X%02X%02X".format(Locale.ROOT, red, green, blue)
        else "#%02X%02X%02X%02X".format(Locale.ROOT, red, green, blue, alpha)
    val css = if (alpha == 0xFF) "rgb($red, $green, $blue)"
        else "rgba($red, $green, $blue, %.3f)".format(Locale.ROOT, alpha / 255f)
    return listOf("Hex" to hex, "RGB" to "$red, $green, $blue", "CSS" to css)
}

@Composable
private fun PreviewInformationTable(
    rows: List<Pair<String, String>>,
    preserveNameSuffix: Boolean,
) {
    val c = LocalAirclipColors.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Information",
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = c.textSecondary,
            modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
        )
        rows.forEachIndexed { index, (label, value) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        when {
                            index % 2 != 0 -> Color.Transparent
                            c.isDark -> Color(0xFF222325)
                            else -> Color(0xFFF2F3F5)
                        },
                    )
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    label,
                    fontSize = 14.sp,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(0.38f),
                )
                if (label == "Name" && preserveNameSuffix) {
                    MiddleEllipsizedText(
                        text = value,
                        style = TextStyle(fontSize = 14.sp, color = c.textPrimary),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                        maxLines = 1,
                        modifier = Modifier.weight(0.62f),
                    )
                } else {
                    Text(
                        value,
                        fontSize = 14.sp,
                        color = c.textPrimary,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(0.62f),
                    )
                }
            }
        }
    }
}

/** Keeps the tail of long titles visible (especially file extensions) instead of clipping it away. */
@Composable
private fun MiddleEllipsizedText(
    text: String,
    style: TextStyle,
    maxLines: Int,
    modifier: Modifier = Modifier,
    textAlign: androidx.compose.ui.text.style.TextAlign? = null,
) {
    BoxWithConstraints(modifier = modifier) {
        val measurer = rememberTextMeasurer()
        val maxWidthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        val displayText = remember(text, style, maxLines, maxWidthPx, measurer) {
            middleEllipsizedText(text, style, maxLines, maxWidthPx, measurer)
        }
        Text(
            text = displayText,
            style = style,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = TextOverflow.Clip,
        )
    }
}

private fun middleEllipsizedText(
    text: String,
    style: TextStyle,
    maxLines: Int,
    maxWidthPx: Int,
    measurer: androidx.compose.ui.text.TextMeasurer,
): String {
    if (text.isBlank() || maxWidthPx <= 0) return text

    val constraints = Constraints(maxWidth = maxWidthPx)
    fun fits(candidate: String): Boolean = !measurer.measure(
        text = candidate,
        style = style,
        maxLines = maxLines,
        overflow = TextOverflow.Clip,
        constraints = constraints,
    ).hasVisualOverflow

    if (fits(text)) return text

    val codePoints = text.codePoints().toArray()
    if (codePoints.size < 2) return text

    // Preserve the final 10 characters where possible (e.g. extension plus filename suffix).
    val tailLength = minOf(10, codePoints.size - 1)
    for (keptTail in tailLength downTo 1) {
        val tail = String(codePoints, codePoints.size - keptTail, keptTail)
        var low = 0
        var high = codePoints.size - keptTail - 1
        var best: String? = null
        while (low <= high) {
            val prefixLength = (low + high) ushr 1
            val candidate = buildString {
                append(String(codePoints, 0, prefixLength))
                append('…')
                append(tail)
            }
            if (fits(candidate)) {
                best = candidate
                low = prefixLength + 1
            } else {
                high = prefixLength - 1
            }
        }
        if (best != null) return best
    }
    return "…" + String(codePoints, codePoints.size - 1, 1)
}

@Composable
private fun CopyConfirmationIcon(
    progress: Float,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Icon(
            painter = painterResource(R.drawable.ic_clip_copy),
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = 1f - progress
                    scaleX = 1f - (0.04f * progress)
                    scaleY = 1f - (0.04f * progress)
                },
        )
        Canvas(Modifier.fillMaxSize()) {
            val start = Offset(size.width * 0.22f, size.height * 0.53f)
            val corner = Offset(size.width * 0.43f, size.height * 0.74f)
            val end = Offset(size.width * 0.80f, size.height * 0.30f)
            val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun between(from: Offset, to: Offset, fraction: Float) = Offset(
                from.x + ((to.x - from.x) * fraction),
                from.y + ((to.y - from.y) * fraction),
            )

            if (progress > 0f && progress <= 0.38f) {
                drawLine(tint, start, between(start, corner, progress / 0.38f), stroke.width, StrokeCap.Round)
            } else if (progress > 0f) {
                drawLine(tint, start, corner, stroke.width, StrokeCap.Round)
                drawLine(tint, corner, between(corner, end, (progress - 0.38f) / 0.62f), stroke.width, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun FileInlinePreview(record: ClipItemRecord, file: File) {
    val metadata = record.file ?: return
    val name = metadata.name.lowercase(Locale.ROOT)
    when {
        metadata.mimeType == "application/pdf" || name.endsWith(".pdf") -> PdfPagesPreview(file)
        isVideoFile(metadata.name, metadata.mimeType) -> {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val aspectRatio = if (metadata.width != null && metadata.height != null && metadata.height > 0) {
                    metadata.width.toFloat() / metadata.height
                } else {
                    16f / 9f
                }
                val previewHeight = if (aspectRatio < 1f) 320.dp else maxWidth / aspectRatio
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(previewHeight)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (LocalAirclipColors.current.isDark) darkPreviewFill else Color.Black)
                        .border(
                            1.dp,
                            if (LocalAirclipColors.current.isDark) darkPreviewBorder else LocalAirclipColors.current.borderSubtle,
                            RoundedCornerShape(10.dp),
                        ),
                ) {
                    AndroidView(
                        factory = { viewContext ->
                            VideoView(viewContext).apply {
                                val controls = MediaController(viewContext)
                                controls.setAnchorView(this)
                                setMediaController(controls)
                                setVideoURI(Uri.fromFile(file))
                            }
                        },
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }
        }
        metadata.mimeType.startsWith("audio/") -> AudioFilePreview(file, metadata.name)
        isImageFile(metadata.name, metadata.mimeType) -> {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val aspectRatio = if (metadata.width != null && metadata.height != null && metadata.height > 0) {
                    metadata.width.toFloat() / metadata.height
                } else {
                    null
                }
                val previewHeight = if (aspectRatio == null || aspectRatio < 1f) 360.dp else maxWidth / aspectRatio
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(previewHeight)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (LocalAirclipColors.current.isDark) darkPreviewFill else LocalAirclipColors.current.bgElevated)
                        .border(
                            1.dp,
                            if (LocalAirclipColors.current.isDark) darkPreviewBorder else LocalAirclipColors.current.borderSubtle,
                            RoundedCornerShape(10.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = file,
                        contentDescription = metadata.name,
                        modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
        }
        metadata.mimeType.startsWith("text/") || listOf(".txt", ".md", ".csv", ".json", ".xml", ".log")
            .any(name::endsWith) -> PlainTextFilePreview(file)
        else -> FileVisual(record, 96.dp, previewSurface = true)
    }
}

@Composable
private fun VideoSnapshotPreview(record: ClipItemRecord) {
    val metadata = record.file ?: return
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val aspectRatio = if (metadata.width != null && metadata.height != null && metadata.height > 0) {
            metadata.width.toFloat() / metadata.height
        } else {
            16f / 9f
        }
        val previewHeight = if (aspectRatio < 1f) 320.dp else maxWidth / aspectRatio
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(previewHeight)
                .clip(RoundedCornerShape(10.dp))
                .background(if (LocalAirclipColors.current.isDark) darkPreviewFill else Color.Black)
                .border(
                    1.dp,
                    if (LocalAirclipColors.current.isDark) darkPreviewBorder else LocalAirclipColors.current.borderSubtle,
                    RoundedCornerShape(10.dp),
                ),
        ) {
            FileVisual(
                record = record,
                size = 104.dp,
                previewSurface = true,
                showBorder = false,
                modifier = Modifier.fillMaxSize(),
                fillThumbnail = true,
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
private fun PlainTextFilePreview(file: File) {
    val c = LocalAirclipColors.current
    val content by produceState(initialValue = "Loading preview…", file.absolutePath) {
        value = withContext(Dispatchers.IO) {
            runCatching { file.readText(Charsets.UTF_8).take(30_000) }
                .getOrElse { "Text preview unavailable" }
        }
    }
    SelectionContainer {
        Text(
            content,
            color = c.textPrimary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (c.isDark) darkPreviewFill else c.bgElevated)
                .border(1.dp, if (c.isDark) darkPreviewBorder else c.borderSubtle, RoundedCornerShape(10.dp))
                .verticalScroll(rememberScrollState()).padding(16.dp),
        )
    }
}

@Composable
private fun PdfPagesPreview(file: File) {
    val pageCount by produceState(initialValue = 0, file.absolutePath) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    PdfRenderer(descriptor).use { renderer -> renderer.pageCount }
                }
            }.getOrDefault(0)
        }
    }
    if (pageCount == 0) {
        Text("PDF preview unavailable", color = LocalAirclipColors.current.textSecondary)
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(pageCount) { pageIndex ->
            val bitmap by produceState<Bitmap?>(initialValue = null, file.absolutePath, pageIndex) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                            PdfRenderer(descriptor).use { renderer ->
                                renderer.openPage(pageIndex).use { page ->
                                    val scale = minOf(900f / page.width.coerceAtLeast(1), 1200f / page.height.coerceAtLeast(1))
                                    val width = (page.width * scale).toInt().coerceIn(1, 900)
                                    val height = (page.height * scale).toInt().coerceIn(1, 1200)
                                    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                                }
                            }
                        }
                    }.getOrNull()
                }
            }
            bitmap?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = "PDF page ${pageIndex + 1} of $pageCount",
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                        .border(
                            1.dp,
                            if (LocalAirclipColors.current.isDark) darkPreviewBorder else LocalAirclipColors.current.borderSubtle,
                            RoundedCornerShape(6.dp),
                        ),
                    contentScale = ContentScale.FillWidth,
                )
            } ?: Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun AudioFilePreview(file: File, name: String) {
    val c = LocalAirclipColors.current
    val context = LocalContext.current
    var player by remember(file.absolutePath) { mutableStateOf<MediaPlayer?>(null) }
    var prepared by remember(file.absolutePath) { mutableStateOf(false) }
    var playing by remember(file.absolutePath) { mutableStateOf(false) }
    DisposableEffect(file.absolutePath) {
        val created = MediaPlayer()
        player = created
        runCatching {
            created.setDataSource(context, Uri.fromFile(file))
            created.setOnPreparedListener { prepared = true }
            created.setOnCompletionListener { playing = false }
            created.prepareAsync()
        }.onFailure { prepared = false }
        onDispose {
            player = null
            runCatching { created.stop() }
            created.release()
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (c.isDark) darkPreviewFill else c.bgElevated)
            .border(1.dp, if (c.isDark) darkPreviewBorder else c.borderSubtle, RoundedCornerShape(12.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Outlined.AudioFile, contentDescription = null, tint = c.accent, modifier = Modifier.size(32.dp))
        Text(name, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton(onClick = {
            player?.let { active ->
                if (active.isPlaying) { active.pause(); playing = false }
                else if (prepared) { active.start(); playing = true }
            }
        }, enabled = prepared) {
            Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, contentDescription = if (playing) "Pause audio preview" else "Play audio preview", tint = c.textPrimary)
        }
    }
}

@Composable
private fun PreviewResourceIconButton(
    @DrawableRes iconRes: Int,
    description: String,
    onClick: () -> Unit,
    tint: Color = Color.Unspecified,
    iconSize: Dp = 24.dp,
) {
    val c = LocalAirclipColors.current
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(52.dp)
            .border(1.dp, c.borderDefault, RoundedCornerShape(12.dp)),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = description,
            tint = if (tint == Color.Unspecified) c.textSecondary else tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

// ── Helpers ───────────────────────────────────────────────────────────────────

internal fun copyRecordToClipboard(context: Context, record: ClipItemRecord) {
    if (runCatching { ImageClipboard.copy(context, record) }.getOrDefault(false)) return
    val mgr = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    if (record.kind == ClipKind.FILE.name) {
        val file = SyncEngine.availableFile(record)
        if (file != null) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            mgr.setPrimaryClip(ClipData.newUri(context.contentResolver, record.file?.name ?: "Airclip file", uri))
            return
        }
    }
    mgr.setPrimaryClip(ClipData.newPlainText("Airclip", record.displayText))
}

private fun openRecordFile(context: Context, record: ClipItemRecord) {
    val file = SyncEngine.availableFile(record) ?: return
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, record.file?.mimeType ?: "application/octet-stream")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun isToday(timestampMs: Long, now: Long): Boolean {
    val c1 = Calendar.getInstance().apply { timeInMillis = timestampMs }
    val c2 = Calendar.getInstance().apply { timeInMillis = now }
    return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
           c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
}

private fun isYesterday(timestampMs: Long, now: Long): Boolean {
    val item = Calendar.getInstance().apply { timeInMillis = timestampMs }
    val yesterday = Calendar.getInstance().apply {
        timeInMillis = now
        add(Calendar.DAY_OF_YEAR, -1)
    }
    return item.get(Calendar.YEAR) == yesterday.get(Calendar.YEAR) &&
           item.get(Calendar.DAY_OF_YEAR) == yesterday.get(Calendar.DAY_OF_YEAR)
}

private fun isThisWeek(timestampMs: Long, now: Long): Boolean {
    val item = Calendar.getInstance().apply { timeInMillis = timestampMs }
    val current = Calendar.getInstance().apply { timeInMillis = now }
    return item.get(Calendar.YEAR) == current.get(Calendar.YEAR) &&
           item.get(Calendar.WEEK_OF_YEAR) == current.get(Calendar.WEEK_OF_YEAR)
}

private fun openRecordLink(context: Context, record: ClipItemRecord) {
    val url = extractUrl(record.displayText) ?: return
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun extractUrl(text: String): String? =
    UrlMetadataLoader.urlsIn(text).firstOrNull() ?: normalizedWebUrl(text)

private val dateFmt = SimpleDateFormat("MMM d", Locale.getDefault())

private fun formatTime(ms: Long): String {
    val now = System.currentTimeMillis()
    val diff = (now - ms).coerceAtLeast(0L)
    val minute = 60_000L
    val hour = 60L * minute
    val day = 24L * hour

    return when {
        diff < minute -> "Just now"
        diff < hour -> "${diff / minute}m ago"
        diff < day -> "${diff / hour}h ago"
        diff < 2L * day -> "Yesterday"
        diff < 7L * day -> "${diff / day}d ago"
        else -> dateFmt.format(Date(ms))
    }
}

private fun recordMatchesSearch(record: ClipItemRecord, query: String): Boolean {
    val n = query.trim()
    if (n.isEmpty()) return true
    val src = sourceNameFor(record.fromDeviceId)
    return record.displayText.contains(n, ignoreCase = true) ||
           record.kind.contains(n, ignoreCase = true) ||
           src.contains(n, ignoreCase = true)
}

private fun sourceNameFor(deviceId: String): String =
    if (deviceId == AirclipIdentity.deviceId) {
        "This device"
    } else {
        AirclipIdentity.deviceNameFor(deviceId) ?: "Remote"
    }

private fun recordKind(record: ClipItemRecord): ClipKind =
    runCatching { ClipKind.valueOf(record.kind) }.getOrDefault(ClipKind.TEXT)
        .let {
            when {
                it == ClipKind.TEXT && parseClipboardColor(record.displayText) != null -> ClipKind.COLOR
                it == ClipKind.TEXT && normalizedWebUrl(record.displayText) != null -> ClipKind.URL
                it == ClipKind.EMAIL -> ClipKind.TEXT
                else -> it
            }
        }
