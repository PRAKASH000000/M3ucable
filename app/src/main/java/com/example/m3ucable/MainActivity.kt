package com.example.m3ucable

import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Collections

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var menuOverlay: LinearLayout
    private lateinit var channelBanner: LinearLayout
    private lateinit var tvBannerNumber: TextView
    private lateinit var tvBannerName: TextView
    private lateinit var tvBannerCategory: TextView
    private lateinit var rvCategories: RecyclerView
    private lateinit var rvChannels: RecyclerView
    private lateinit var btnFavCurrent: Button

    private var allChannels: List<Channel> = emptyList()
    private var categories: List<String> = emptyList()
    private var filteredChannels: List<Channel> = emptyList()
    private var favoriteUrlsOrder: MutableList<String> = mutableListOf()
    private var selectedCategory: String = "All Channels"
    private var currentChannelIndex = 0
    private var resizeModeIndex = 0

    private val bannerHandler = Handler(Looper.getMainLooper())
    private val hideBannerRunnable = Runnable { channelBanner.visibility = View.GONE }

    private val resizeModes = listOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_FILL,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        playerView = findViewById(R.id.player_view)
        menuOverlay = findViewById(R.id.menu_overlay)
        channelBanner = findViewById(R.id.channel_banner)
        tvBannerNumber = findViewById(R.id.tv_banner_number)
        tvBannerName = findViewById(R.id.tv_banner_name)
        tvBannerCategory = findViewById(R.id.tv_banner_category)
        rvCategories = findViewById(R.id.rv_categories)
        rvChannels = findViewById(R.id.rv_channels)
        btnFavCurrent = findViewById(R.id.btn_fav_current)

        rvCategories.layoutManager = LinearLayoutManager(this)
        rvChannels.layoutManager = LinearLayoutManager(this)

        player = ExoPlayer.Builder(this).build()
        playerView.player = player

        playerView.setOnClickListener { toggleMenu() }

        findViewById<Button>(R.id.btn_m3u_url).setOnClickListener { showM3uUrlDialog() }
        btnFavCurrent.setOnClickListener {
            allChannels.getOrNull(currentChannelIndex)?.let { toggleFavorite(it) }
        }
        findViewById<Button>(R.id.btn_reorder_fav).setOnClickListener { showReorderFavoritesDialog() }
        findViewById<Button>(R.id.btn_tracks).setOnClickListener { showTrackSelector() }
        findViewById<Button>(R.id.btn_resize).setOnClickListener { cycleResizeMode() }

        loadSavedFavorites()

        val prefs = getSharedPreferences("cable_prefs", Context.MODE_PRIVATE)
        val savedUrl = prefs.getString("m3u_url", "").orEmpty()
        if (savedUrl.isBlank()) {
            showM3uUrlDialog()
        } else {
            loadPlaylist(savedUrl)
        }
    }

    private fun loadSavedFavorites() {
        val prefs = getSharedPreferences("cable_prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("favorite_urls_ordered", "").orEmpty()
        favoriteUrlsOrder = if (raw.isBlank()) {
            mutableListOf()
        } else {
            raw.split("|||").filter { it.isNotBlank() }.toMutableList()
        }
    }

    private fun saveFavorites() {
        getSharedPreferences("cable_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("favorite_urls_ordered", favoriteUrlsOrder.joinToString("|||"))
            .apply()
    }

    private fun toggleFavorite(channel: Channel) {
        val added = if (favoriteUrlsOrder.contains(channel.streamUrl)) {
            favoriteUrlsOrder.remove(channel.streamUrl)
            false
        } else {
            favoriteUrlsOrder.add(channel.streamUrl)
            true
        }

        saveFavorites()
        updateFavButtonState()

        val msg = if (added) "Added ★ ${channel.name}" else "Removed ${channel.name}"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

        filterByCategory(selectedCategory)
    }

    private fun updateFavButtonState() {
        val current = allChannels.getOrNull(currentChannelIndex)
        val isFav = current != null && favoriteUrlsOrder.contains(current.streamUrl)
        btnFavCurrent.text = if (isFav) "★ Saved" else "☆ Fav"
    }

    private fun showReorderFavoritesDialog() {
        val favChannels = getOrderedFavoriteChannels()
        if (favChannels.size < 2) {
            Toast.makeText(this, "Add at least 2 favorites to reorder", Toast.LENGTH_SHORT).show()
            return
        }

        val names = favChannels.mapIndexed { idx, ch -> "${idx + 1}. ${ch.name}" }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Select Channel to Move")
            .setItems(names) { _, selectedIdx ->
                showMoveDirectionDialog(selectedIdx)
            }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun showMoveDirectionDialog(index: Int) {
        val favChannels = getOrderedFavoriteChannels()
        val channel = favChannels.getOrNull(index) ?: return

        val options = arrayOf("▲ Move Up", "▼ Move Down")
        AlertDialog.Builder(this)
            .setTitle("Move ${channel.name}")
            .setItems(options) { _, which ->
                val urlIndex = favoriteUrlsOrder.indexOf(channel.streamUrl)
                if (urlIndex != -1) {
                    if (which == 0 && urlIndex > 0) {
                        Collections.swap(favoriteUrlsOrder, urlIndex, urlIndex - 1)
                    } else if (which == 1 && urlIndex < favoriteUrlsOrder.lastIndex) {
                        Collections.swap(favoriteUrlsOrder, urlIndex, urlIndex + 1)
                    }
                    saveFavorites()
                    if (selectedCategory == "★ Favorites") {
                        filterByCategory("★ Favorites")
                    }
                }
                showReorderFavoritesDialog()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun getOrderedFavoriteChannels(): List<Channel> {
        val channelMap = allChannels.associateBy { it.streamUrl }
        return favoriteUrlsOrder.mapNotNull { channelMap[it] }
    }
    private fun showM3uUrlDialog() {
        val prefs = getSharedPreferences("cable_prefs", Context.MODE_PRIVATE)
        val input = EditText(this).apply {
            hint = "https://example.com"
            setText(prefs.getString("m3u_url", ""))
        }

        AlertDialog.Builder(this)
            .setTitle("Enter M3U Playlist Link")
            .setView(input)
            .setPositiveButton("Load") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) {
                    prefs.edit().putString("m3u_url", url).apply()
                    loadPlaylist(url)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadPlaylist(url: String) {
        Toast.makeText(this, "Loading channels...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val client = OkHttpClient()
                val request = Request.Builder().url(url).build()
                val response = client.newCall(request).execute()
                val body = response.body?.string().orEmpty()
                val parsed = M3uParser.parse(body)

                withContext(Dispatchers.Main) {
                    if (parsed.isEmpty()) {
                        Toast.makeText(this@MainActivity, "No channels found in M3U", Toast.LENGTH_LONG).show()
                        return@withContext
                    }
                    allChannels = parsed
                    categories = listOf("★ Favorites", "All Channels") + parsed.map { it.category }.distinct()
                    setupCategoryList()

                    val initialCategory = if (getOrderedFavoriteChannels().isNotEmpty()) "★ Favorites" else "All Channels"
                    filterByCategory(initialCategory)

                    val prefs = getSharedPreferences("cable_prefs", Context.MODE_PRIVATE)
                    val lastIndex = prefs.getInt("last_channel", 0).coerceIn(0, allChannels.lastIndex)
                    playChannel(allChannels[lastIndex])
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "Failed to load M3U: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun setupCategoryList() {
        rvCategories.adapter = SimpleTextAdapter(
            items = categories,
            onClick = { position -> filterByCategory(categories[position]) }
        )
    }

    private fun filterByCategory(category: String) {
        selectedCategory = category
        filteredChannels = when (category) {
            "★ Favorites" -> getOrderedFavoriteChannels()
            "All Channels" -> allChannels
            else -> allChannels.filter { it.category == category }
        }

        val labels = filteredChannels.mapIndexed { idx, channel ->
            if (category == "★ Favorites") {
                String.format("%03d  ★ %s", idx + 1, channel.name)
            } else {
                val star = if (favoriteUrlsOrder.contains(channel.streamUrl)) "★ " else ""
                String.format("%03d  %s%s", channel.number, star, channel.name)
            }
        }

        rvChannels.adapter = SimpleTextAdapter(
            items = labels,
            onClick = { position ->
                playChannel(filteredChannels[position])
                menuOverlay.visibility = View.GONE
            },
            onLongClick = { position ->
                toggleFavorite(filteredChannels[position])
            }
        )
    }

    private fun playChannel(channel: Channel) {
        currentChannelIndex = allChannels.indexOf(channel).coerceAtLeast(0)
        getSharedPreferences("cable_prefs", Context.MODE_PRIVATE)
            .edit()
            .putInt("last_channel", currentChannelIndex)
            .apply()

        updateFavButtonState()

        val okHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                channel.headers.forEach { (k, v) -> req.addHeader(k, v) }
                chain.proceed(req.build())
            }
            .build()

        val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
        val mediaSource = DefaultMediaSourceFactory(dataSourceFactory)
            .createMediaSource(MediaItem.fromUri(channel.streamUrl))

        player.setMediaSource(mediaSource)
        player.prepare()
        player.playWhenReady = true

        showChannelBanner(channel)
    }

    private fun showChannelBanner(channel: Channel) {
        val star = if (favoriteUrlsOrder.contains(channel.streamUrl)) "★ " else ""
        val displayNum = if (selectedCategory == "★ Favorites") {
            val favIdx = getOrderedFavoriteChannels().indexOf(channel)
            if (favIdx != -1) favIdx + 1 else channel.number
        } else {
            channel.number
        }

        tvBannerNumber.text = String.format("%03d", displayNum)
        tvBannerName.text = "$star${channel.name}"
        tvBannerCategory.text = channel.category
        channelBanner.visibility = View.VISIBLE

        bannerHandler.removeCallbacks(hideBannerRunnable)
        bannerHandler.postDelayed(hideBannerRunnable, 4000)
    }

    private fun toggleMenu() {
        if (menuOverlay.visibility == View.VISIBLE) {
            menuOverlay.visibility = View.GONE
        } else {
            updateFavButtonState()
            menuOverlay.visibility = View.VISIBLE
            rvChannels.requestFocus()
        }
    }

    private fun showTrackSelector() {
        TrackSelectionDialogBuilder(
            this,
            "Select Audio / Subtitle Track",
            player,
            androidx.media3.common.C.TRACK_TYPE_AUDIO
        ).build().show()
    }

    private fun cycleResizeMode() {
        resizeModeIndex = (resizeModeIndex + 1) % resizeModes.size
        playerView.resizeMode = resizeModes[resizeModeIndex]
        val modeName = when (resizeModeIndex) {
            0 -> "Fit"
            1 -> "Stretch"
            else -> "Zoom"
        }
        Toast.makeText(this, "Aspect: $modeName", Toast.LENGTH_SHORT).show()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (menuOverlay.visibility != View.VISIBLE && allChannels.isNotEmpty()) {
            val favList = getOrderedFavoriteChannels()
            val activeList = if (selectedCategory == "★ Favorites" && favList.isNotEmpty()) {
                favList
            } else {
                allChannels
            }
            val currentChannel = allChannels.getOrNull(currentChannelIndex)
            val posInActive = activeList.indexOf(currentChannel).coerceAtLeast(0)

            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    val next = (posInActive + 1) % activeList.size
                    playChannel(activeList[next])
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    val prev = (posInActive - 1 + activeList.size) % activeList.size
                    playChannel(activeList[prev])
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_LEFT -> {
                    toggleMenu()
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (menuOverlay.visibility == View.VISIBLE) {
            menuOverlay.visibility = View.GONE
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        bannerHandler.removeCallbacks(hideBannerRunnable)
        player.release()
    }

    private class SimpleTextAdapter(
        private val items: List<String>,
        private val onClick: (Int) -> Unit,
        private val onLongClick: ((Int) -> Unit)? = null
    ) : RecyclerView.Adapter<SimpleTextAdapter.VH>() {

        class VH(val textView: TextView) : RecyclerView.ViewHolder(textView)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val tv = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_simple_row, parent, false) as TextView
            return VH(tv)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.textView.text = items[position]
            holder.textView.setOnClickListener { onClick(position) }
            holder.textView.setOnLongClickListener {
                onLongClick?.invoke(position)
                true
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
