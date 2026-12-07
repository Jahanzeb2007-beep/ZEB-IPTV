package `is`.xyz.mpv.live

import `is`.xyz.mpv.MPVActivity
import `is`.xyz.mpv.MainActivity
import `is`.xyz.mpv.R
import `is`.xyz.mpv.Utils
import `is`.xyz.mpv.preferences.PreferenceActivity
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.util.concurrent.Executors

class LiveActivity : AppCompatActivity() {
    private lateinit var repo: LiveRepository
    private lateinit var adapter: ChannelAdapter
    private lateinit var toolbar: MaterialToolbar
    private lateinit var chips: ChipGroup
    private lateinit var progress: LinearProgressIndicator
    private lateinit var status: TextView
    private lateinit var empty: TextView
    private lateinit var search: EditText

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(2)
    private var job: CheckJob? = null
    private var generation = 0
    private var refreshPending = false

    private var tabs: List<Sources.Tab> = emptyList()
    private var current: Sources.Tab? = null
    private var allChannels: List<Channel> = emptyList()
    private val working = ArrayList<Channel>()
    private var showAll = false
    private var offlineCopy = false
    private var groupFilter: String? = null
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPlaylist(uri)
    }
    private val epg by lazy { EpgStore(applicationContext) }
    private var epgMap: Map<String, List<Programme>> = emptyMap()
    private var epgUrlList: List<String> = emptyList()
    private val parental by lazy { Parental(applicationContext) }
    private val tzCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val createBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) writeBackup(uri)
    }
    private val pickBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readBackup(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_live)
        Utils.handleInsetsAsPadding(findViewById(R.id.live_root))

        repo = LiveRepository(applicationContext)
        toolbar = findViewById(R.id.live_toolbar)
        chips = findViewById(R.id.live_chips)
        progress = findViewById(R.id.live_progress)
        status = findViewById(R.id.live_status)
        empty = findViewById(R.id.live_empty)
        search = findViewById(R.id.live_search)

        toolbar.inflateMenu(R.menu.live_menu)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_enhance -> showEnhanceDialog()
                R.id.action_refresh -> current?.let { selectTab(it, true) }
                R.id.action_toggle_all -> toggleShowAll()
                R.id.action_add -> guarded { showAddDialog() }
                R.id.action_open -> guarded { startActivity(Intent(this, MainActivity::class.java)) }
                R.id.action_settings -> guarded { startActivity(Intent(this, PreferenceActivity::class.java)) }
                R.id.action_zeb_settings -> startActivity(Intent(this, ZebSettingsActivity::class.java))
                R.id.action_movies -> guarded { startActivity(Intent(this, MoviesActivity::class.java)) }
                R.id.action_epg -> guarded { showEpgDialog() }
                R.id.action_groups -> showGroupsDialog()
                R.id.action_xtream -> guarded { showXtreamDialog() }
                R.id.action_import -> guarded { pickFile.launch(arrayOf("*/*")) }
                R.id.action_dns -> guarded { showDnsDialog() }
                R.id.action_multiview -> openMultiView()
                R.id.action_backup -> guarded { createBackup.launch("zeb-iptv-backup.json") }
                R.id.action_restore -> guarded { pickBackup.launch(arrayOf("*/*")) }
                R.id.action_parental -> showParentalDialog()
                R.id.action_speedtest -> showSpeedTest()
                R.id.action_proxy -> showProxyDialog()
                R.id.action_epg_search -> showEpgSearch()
            }
            true
        }

        adapter = ChannelAdapter(
            onClick = { openItem(it) },
            onLongClick = { showChannelActions(it) },
            isFavorite = { repo.isFavorite(it) },
            nowText = { c ->
                EpgStore.describe(epgMap[epgKey(c)], System.currentTimeMillis())
            }
        )
        val list = findViewById<RecyclerView>(R.id.live_list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        list.setHasFixedSize(true)

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { applyFilter() }
        })

        buildChips(Sources.DEFAULT_TAB)
        autoUpdateCheck()
        showLastCrash()
    }

    /** If the app crashed last time, show the real reason once (and let the user copy it). */
    private fun showLastCrash() {
        val f = java.io.File(filesDir, `is`.xyz.mpv.ZebApp.CRASH_FILE)
        if (!f.exists()) return
        val text = try { f.readText() } catch (e: Exception) { return }
        f.delete()
        val tv = TextView(this)
        tv.text = text.take(6000)
        tv.textSize = 11f
        tv.setTextIsSelectable(true)
        val pad = Utils.convertDp(this, 16f)
        tv.setPadding(pad, pad, pad, pad)
        val sv = android.widget.ScrollView(this)
        sv.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("Last crash reason")
            .setView(sv)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("crash", text))
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ update pop-up

    /** At most every 12 h: ask GitHub for a newer release and, if there is one, slide a banner in from the top. */
    private fun autoUpdateCheck() {
        val p = PreferenceManager.getDefaultSharedPreferences(this)
        if (!p.getBoolean(Updater.PREF_AUTO, true)) return
        val last = p.getLong(Updater.PREF_LAST, 0)
        if (System.currentTimeMillis() - last < Updater.CHECK_EVERY_MS) return
        Thread {
            val info = Updater.fetch()
            if (info != null) p.edit().putLong(Updater.PREF_LAST, System.currentTimeMillis()).apply()
            if (info != null && info.newer) {
                main.post { if (!isFinishing && !isDestroyed) showUpdateBanner(info) }
            }
        }.start()
    }

    private fun showUpdateBanner(info: Updater.Info) {
        val host = findViewById<android.view.ViewGroup>(android.R.id.content)
        val dp = resources.displayMetrics.density
        val banner = TextView(this).apply {
            text = this@LiveActivity.getString(R.string.zeb_update_banner, info.tag)
            setTextColor(android.graphics.Color.WHITE)
            textSize = 14.5f
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((18 * dp).toInt(), (14 * dp).toInt(), (18 * dp).toInt(), (14 * dp).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(this@LiveActivity.getColor(R.color.nazara_primary))
                cornerRadius = 16 * dp
            }
            elevation = 12 * dp
            isClickable = true
            isFocusable = true
            alpha = 0f
            translationY = -80 * dp
        }
        banner.setOnClickListener {
            host.removeView(banner)
            startActivity(Intent(this@LiveActivity, UpdateActivity::class.java))
        }
        val sbId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val sb = if (sbId > 0) resources.getDimensionPixelSize(sbId) else (24 * dp).toInt()
        val lp = android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.TOP
        ).apply { setMargins((16 * dp).toInt(), sb + (8 * dp).toInt(), (16 * dp).toInt(), 0) }
        host.addView(banner, lp)
        banner.animate().alpha(1f).translationY(0f).setDuration(300).start()
        main.postDelayed({
            banner.animate().alpha(0f).translationY(-80 * dp).setDuration(300)
                .withEndAction { host.removeView(banner) }.start()
        }, 7000)
    }

    override fun onResume() {
        super.onResume()
        // stars may have changed
        adapter.notifyDataSetChanged()
    }

    override fun onDestroy() {
        job?.cancel()
        io.shutdownNow()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ------------------------------------------------------------------ tabs

    private fun buildChips(selectId: String) {
        tabs = Sources.builtIn() + repo.customTabs()
        chips.setOnCheckedStateChangeListener(null)
        chips.removeAllViews()
        var target: Chip? = null
        for (t in tabs) {
            val chip = layoutInflater.inflate(R.layout.item_chip, chips, false) as Chip
            chip.id = View.generateViewId()
            chip.text = t.title
            chip.tag = t.id
            if (t.id.startsWith("custom_") || t.id.startsWith("xt_")) {
                chip.setOnLongClickListener { guarded { confirmRemoveCustom(t) }; true }
            }
            chips.addView(chip)
            if (t.id == selectId) target = chip
        }
        chips.setOnCheckedStateChangeListener { group, ids ->
            if (ids.isNotEmpty()) {
                val chip = group.findViewById<Chip>(ids[0])
                val t = tabs.firstOrNull { it.id == chip.tag }
                if (t != null) selectTab(t)
            }
        }
        (target ?: chips.getChildAt(2) as Chip).isChecked = true
    }

    private fun selectTab(tab: Sources.Tab, forceRefresh: Boolean = false) {
        current = tab
        generation++
        val gen = generation
        job?.cancel()
        job = null
        working.clear()
        allChannels = emptyList()
        showAll = false
        offlineCopy = false
        groupFilter = null
        epgMap = emptyMap()
        applyFilter()

        if (tab.id == Sources.FAV_ID || tab.id == Sources.RECENT_ID) {
            val isFav = tab.id == Sources.FAV_ID
            val l = if (isFav) repo.favorites() else repo.recent()
            allChannels = l
            working.addAll(l)
            progress.visibility = View.GONE
            status.text = if (isFav)
                getString(R.string.nazara_fav_count, l.size)
            else
                getString(R.string.nazara_recent_count, l.size)
            applyFilter()
            return
        }

        progress.visibility = View.VISIBLE
        progress.isIndeterminate = true
        status.text = getString(R.string.nazara_loading)
        if (forceRefresh) repo.clearAlive(tab.id)
        io.execute {
            val res = repo.load(tab)
            main.post { if (gen == generation) onLoaded(tab, res) }
        }
    }

    private fun onLoaded(tab: Sources.Tab, res: LiveRepository.Loaded) {
        if (res.error) {
            progress.visibility = View.GONE
            status.text = getString(R.string.nazara_load_failed)
            applyFilter()
            return
        }
        allChannels = res.channels
        offlineCopy = res.offline
        loadEpg(tab, res.epgUrls)
        val alive = if (tab.xtream != null) null else repo.readAlive(tab.id)
        if (tab.xtream != null) {
            // Xtream providers often limit parallel connections, so the channels are not tested one by one
            showAll = true
            working.addAll(allChannels)
            progress.visibility = View.GONE
            var s = getString(R.string.nazara_xt_count, allChannels.size)
            if (offlineCopy) s += getString(R.string.nazara_offline)
            status.text = s
        } else if (res.serverChecked) {
            // tested by the server every 12 h: show everything immediately (fast start on weak phones)
            working.addAll(allChannels)
            progress.visibility = View.GONE
            setWorkingStatus(true)
        } else if (alive != null) {
            working.addAll(allChannels.filter { it.url in alive })
            progress.visibility = View.GONE
            setWorkingStatus(true)
        } else if (allChannels.size > AUTO_CHECK_MAX) {
            showAll = true
            working.addAll(allChannels)
            progress.visibility = View.GONE
            status.text = getString(R.string.nazara_large_list, allChannels.size)
        } else {
            startCheck()
        }
        applyFilter()
    }

    private fun setWorkingStatus(fromCache: Boolean) {
        var s = if (fromCache)
            getString(R.string.nazara_working_cached, working.size)
        else
            getString(R.string.nazara_working, working.size)
        if (offlineCopy) s += getString(R.string.nazara_offline)
        status.text = s
    }

    // ------------------------------------------------------------ live check

    private fun startCheck() {
        val tab = current ?: return
        val gen = generation
        job?.cancel()
        showAll = false
        working.clear()
        val candidates = allChannels.filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
        progress.visibility = View.VISIBLE
        progress.isIndeterminate = false
        progress.max = if (candidates.isEmpty()) 1 else candidates.size
        progress.progress = 0
        status.text = getString(R.string.nazara_checking, 0, candidates.size, 0)

        job = CheckJob(candidates, object : CheckJob.Listener {
            override fun onAlive(c: Channel) {
                if (gen != generation) return
                working.add(c)
                scheduleRefresh()
            }

            override fun onProgress(done: Int, total: Int) {
                if (gen != generation) return
                progress.progress = done
                status.text = getString(R.string.nazara_checking, done, total, working.size)
            }

            override fun onFinished() {
                if (gen != generation) return
                working.sortBy { it.name.lowercase() }
                repo.writeAlive(tab.id, working.map { it.url })
                progress.visibility = View.GONE
                setWorkingStatus(false)
                applyFilter()
            }
        }, DeviceProfile.checkThreads(this))
        job?.start()
    }

    private fun toggleShowAll() {
        val tab = current ?: return
        if (tab.id == Sources.FAV_ID || tab.id == Sources.RECENT_ID || tab.xtream != null || allChannels.isEmpty()) return
        showAll = !showAll
        if (showAll) {
            job?.cancel()
            progress.visibility = View.GONE
            working.clear()
            working.addAll(allChannels)
            status.text = getString(R.string.nazara_all_unchecked, allChannels.size)
            applyFilter()
        } else {
            val alive = repo.readAlive(tab.id)
            if (alive != null) {
                working.clear()
                working.addAll(allChannels.filter { it.url in alive })
                setWorkingStatus(true)
                applyFilter()
            } else {
                startCheck()
            }
        }
    }

    // ---------------------------------------------------------------- list

    private fun scheduleRefresh() {
        if (refreshPending) return
        refreshPending = true
        main.postDelayed({
            refreshPending = false
            applyFilter()
        }, 400)
    }

    private fun applyFilter() {
        val q = search.text.toString().trim().lowercase()
        val g = groupFilter
        val grouped: List<Channel> = if (g == null) working else working.filter { it.group == g }
        val base: List<Channel> = if (parental.isKids()) grouped.filter { parental.allowed(it) } else grouped
        val list: List<Channel> = if (q.isEmpty()) {
            ArrayList(base)
        } else {
            base.filter { it.name.lowercase().contains(q) || it.group.lowercase().contains(q) }
        }
        adapter.submit(list)
        empty.visibility = if (list.isEmpty() && progress.visibility != View.VISIBLE) View.VISIBLE else View.GONE
    }

    private fun play(c: Channel) {
        repo.addRecent(c)
        val i = Intent(this, MPVActivity::class.java)
        i.action = Intent.ACTION_VIEW
        i.data = Uri.parse(if (StreamProxy.useForLive(this)) StreamProxy.wrap(this, c.url) else c.url)
        i.putExtra("title", c.name)
        startActivity(i)
    }

    /** Same as [play] but always through the built-in proxy (for streams that answer 403 to the player). */
    private fun playViaProxy(c: Channel) {
        repo.addRecent(c)
        val i = Intent(this, MPVActivity::class.java)
        i.action = Intent.ACTION_VIEW
        i.data = Uri.parse(StreamProxy.wrap(this, c.url))
        i.putExtra("title", c.name)
        startActivity(i)
    }

    private fun toggleFavorite(c: Channel) {
        val nowFav = repo.toggleFavorite(c)
        Toast.makeText(
            this,
            if (nowFav) R.string.nazara_fav_added else R.string.nazara_fav_removed,
            Toast.LENGTH_SHORT
        ).show()
        if (current?.id == Sources.FAV_ID) {
            current?.let { selectTab(it) }
        } else {
            adapter.notifyDataSetChanged()
        }
    }

    // ------------------------------------------------------------------ EPG

    /** Key under which a channel's guide is stored: its tvg-id, or (when it has none) its normalised name. */
    private fun epgKey(c: Channel): String = if (c.tvgId.isNotEmpty()) c.tvgId else "n:" + EpgStore.norm(c.name)

    private fun loadEpg(tab: Sources.Tab, headerUrls: List<String>) {
        val gen = generation
        val custom = repo.epgCustomUrl()
        val own = if (tab.urls.isNotEmpty()) repo.epgFor(tab.urls[0]) else ""
        val urls = (
            (if (own.isNotBlank()) listOf(own) else emptyList()) +
            (if (custom.isNotBlank()) listOf(custom) else emptyList()) +
            headerUrls + epg.defaultUrls(tab.id)
        ).distinct()
        epgUrlList = urls
        val wanted = allChannels.map { it.tvgId }.filter { it.isNotEmpty() }.toHashSet()
        val nameKeys = HashMap<String, String>()
        for (c in allChannels) {
            val n = EpgStore.norm(c.name)
            if (n.isNotEmpty()) nameKeys.putIfAbsent(n, epgKey(c))
        }
        if (urls.isEmpty() || nameKeys.isEmpty()) return
        val mergeAll = tab.id == "curated" || tab.id == "world" || tab.id == "kids" || tab.id == "movies"
        io.execute {
            val map = epg.load(urls, wanted, nameKeys, mergeAll)
            main.post {
                if (gen == generation) {
                    epgMap = map
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    private fun showEpgDialog() {
        val input = EditText(this)
        input.hint = getString(R.string.nazara_epg_hint)
        input.setSingleLine(true)
        input.setText(repo.epgCustomUrl())
        val pad = Utils.convertDp(this, 20f)
        val box = android.widget.FrameLayout(this)
        box.setPadding(pad, pad / 2, pad, 0)
        box.addView(input)
        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_epg_title)
            .setView(box)
            .setPositiveButton(R.string.nazara_save) { _, _ ->
                repo.setEpgCustomUrl(input.text.toString())
                current?.let { selectTab(it) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------ custom playlists

    private fun showAddDialog() {
        val pad = Utils.convertDp(this, 20f)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(pad, pad / 2, pad, 0)
        val input = EditText(this)
        input.hint = "https://example.com/list.m3u"
        input.setSingleLine(true)
        val epgInput = EditText(this)
        epgInput.hint = getString(R.string.nazara_epg_playlist_hint)
        epgInput.setSingleLine(true)
        box.addView(input)
        box.addView(epgInput)
        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_add_title)
            .setView(box)
            .setPositiveButton(R.string.nazara_save) { _, _ ->
                val url = input.text.toString().trim()
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    repo.addCustom(url)
                    val g = epgInput.text.toString().trim()
                    if (g.startsWith("http://") || g.startsWith("https://")) repo.setEpgFor(url, g)
                    val id = repo.customTabs().firstOrNull { it.urls[0] == url }?.id ?: Sources.DEFAULT_TAB
                    buildChips(id)
                } else {
                    Toast.makeText(this, R.string.nazara_bad_url, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** TV guide link of one playlist (tried before the general guide link). */
    private fun showPlaylistEpgDialog(tab: Sources.Tab) {
        val url = tab.urls.firstOrNull() ?: return
        val input = EditText(this)
        input.hint = getString(R.string.nazara_epg_playlist_hint)
        input.setSingleLine(true)
        input.setText(repo.epgFor(url))
        val pad = Utils.convertDp(this, 20f)
        val box = android.widget.FrameLayout(this)
        box.setPadding(pad, pad / 2, pad, 0)
        box.addView(input)
        AlertDialog.Builder(this)
            .setTitle(tab.title)
            .setView(box)
            .setPositiveButton(R.string.nazara_save) { _, _ ->
                repo.setEpgFor(url, input.text.toString())
                current?.let { selectTab(it) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmRemoveCustom(tab: Sources.Tab) {
        AlertDialog.Builder(this)
            .setTitle(tab.title)
            .setMessage(R.string.nazara_remove_msg)
            .setPositiveButton(R.string.nazara_remove) { _, _ ->
                val acc = tab.xtream
                if (acc != null) repo.removeXtream(acc) else repo.removeCustom(tab.urls[0])
                buildChips(Sources.DEFAULT_TAB)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .also { b ->
                if (tab.xtream == null) b.setNeutralButton(R.string.nazara_menu_epg) { _, _ -> showPlaylistEpgDialog(tab) }
            }
            .show()
    }

    // ------------------------------------------------ categories / xtream / file

    private fun showGroupsDialog() {
        val groups = working.map { it.group }.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase() }
        if (groups.isEmpty()) {
            Toast.makeText(this, R.string.nazara_no_groups, Toast.LENGTH_SHORT).show()
            return
        }
        val names = ArrayList<String>()
        names.add(getString(R.string.nazara_all_categories))
        names.addAll(groups)
        val g = groupFilter
        val selected = if (g == null) 0 else (groups.indexOf(g) + 1)
        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_menu_groups)
            .setSingleChoiceItems(names.toTypedArray(), selected) { d, which ->
                groupFilter = if (which == 0) null else groups[which - 1]
                applyFilter()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showXtreamDialog() {
        val pad = Utils.convertDp(this, 20f)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(pad, pad / 2, pad, 0)

        val server = EditText(this)
        server.hint = getString(R.string.nazara_xt_server)
        server.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val user = EditText(this)
        user.hint = getString(R.string.nazara_xt_user)
        user.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val pass = EditText(this)
        pass.hint = getString(R.string.nazara_xt_pass)
        pass.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        box.addView(server)
        box.addView(user)
        box.addView(pass)

        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_xt_title)
            .setView(box)
            .setPositiveButton(R.string.nazara_save) { _, _ ->
                val acc = XtreamAccount.fromInput(
                    server.text.toString(), user.text.toString(), pass.text.toString()
                )
                if (acc == null) {
                    Toast.makeText(this, R.string.nazara_xt_bad, Toast.LENGTH_SHORT).show()
                } else {
                    repo.addXtream(acc)
                    val id = repo.customTabs().firstOrNull { it.xtream == acc && !it.vod }?.id ?: Sources.DEFAULT_TAB
                    buildChips(id)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun importPlaylist(uri: Uri) {
        io.execute {
            try {
                var name = "playlist"
                contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0 && c.moveToFirst()) {
                        val n = c.getString(i)
                        if (!n.isNullOrBlank()) name = n
                    }
                }
                val text = contentResolver.openInputStream(uri)?.use { ins ->
                    val bos = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(65536)
                    var total = 0
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_IMPORT) throw java.io.IOException("file too big")
                        bos.write(buf, 0, n)
                    }
                    bos.toString("UTF-8")
                }
                if (text == null || !text.contains("#EXTINF")) {
                    main.post { Toast.makeText(this, R.string.nazara_import_bad, Toast.LENGTH_LONG).show() }
                } else {
                    val url = repo.importLocal(name, text)
                    main.post {
                        val id = repo.customTabs().firstOrNull { it.urls.firstOrNull() == url }?.id ?: Sources.DEFAULT_TAB
                        buildChips(id)
                    }
                }
            } catch (e: Exception) {
                main.post { Toast.makeText(this, R.string.nazara_import_fail, Toast.LENGTH_LONG).show() }
            }
        }
    }

    // ------------------------------------------------ item actions

    private fun openItem(c: Channel) {
        if (c.url.startsWith(Channel.SERIES_PREFIX)) showSeries(c) else play(c)
    }

    private fun showChannelActions(c: Channel) {
        if (c.url.startsWith(Channel.SERIES_PREFIX)) {
            toggleFavorite(c)
            return
        }
        val items = arrayOf(
            getString(R.string.nazara_act_fav),
            getString(R.string.nazara_act_guide),
            getString(R.string.nazara_act_cast),
            getString(R.string.nazara_act_proxy)
        )
        AlertDialog.Builder(this)
            .setTitle(c.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> toggleFavorite(c)
                    1 -> showSchedule(c)
                    2 -> CastHelper.cast(this, c.url, c.name) { }
                    3 -> playViaProxy(c)
                }
            }
            .show()
    }

    // ------------------------------------------------ Xtream series

    private fun showSeries(c: Channel) {
        val acc = current?.xtream ?: repo.xtreamAccounts().firstOrNull()
        if (acc == null) {
            Toast.makeText(this, R.string.nazara_series_none, Toast.LENGTH_SHORT).show()
            return
        }
        val id = c.url.removePrefix(Channel.SERIES_PREFIX)
        Toast.makeText(this, R.string.nazara_series_loading, Toast.LENGTH_SHORT).show()
        io.execute {
            val eps = XtreamClient.seriesEpisodes(acc, id)
            main.post {
                if (isFinishing || isDestroyed) return@post
                if (eps.isNullOrEmpty()) {
                    Toast.makeText(this, R.string.nazara_series_none, Toast.LENGTH_SHORT).show()
                    return@post
                }
                val items = eps.map { getString(R.string.nazara_ep_item, it.season, it.num, it.title) }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle(c.name)
                    .setItems(items) { _, w ->
                        play(Channel(c.name + " \u00b7 " + items[w], eps[w].url, c.group, c.logo))
                    }
                    .show()
            }
        }
    }

    // ------------------------------------------------ programme guide, catch-up, reminders

    private fun showSchedule(c: Channel) {
        if (epgUrlList.isEmpty()) {
            Toast.makeText(this, R.string.nazara_guide_none, Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, R.string.nazara_guide_loading, Toast.LENGTH_SHORT).show()
        val urls = epgUrlList
        io.execute {
            val now = System.currentTimeMillis()
            val day = 24L * 3600 * 1000
            val list = epg.schedule(urls, c.tvgId, c.name, now - day, now + day)
            main.post {
                if (isFinishing || isDestroyed) return@post
                if (list.isEmpty()) {
                    Toast.makeText(this, R.string.nazara_guide_none, Toast.LENGTH_SHORT).show()
                    return@post
                }
                val fmt = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault())
                val t = System.currentTimeMillis()
                val items = list.map { p ->
                    val mark = when {
                        p.stop <= t -> "\u25C0 "
                        p.start <= t -> "\u25B6 "
                        else -> "\u23F0 "
                    }
                    mark + fmt.format(java.util.Date(p.start)) + "  " + p.title
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle(c.name)
                    .setItems(items) { _, w -> onProgramme(c, list[w]) }
                    .show()
            }
        }
    }

    private fun onProgramme(c: Channel, p: Programme) {
        val now = System.currentTimeMillis()
        when {
            p.stop <= now -> playCatchup(c, p)
            p.start <= now -> play(c)
            else -> remind(c, p)
        }
    }

    private fun playCatchup(c: Channel, p: Programme) {
        if (c.catchupDays <= 0) {
            Toast.makeText(this, R.string.nazara_catchup_fail, Toast.LENGTH_LONG).show()
            return
        }
        val m = Regex("^(https?://[^/]+)/live/([^/]+)/([^/]+)/").find(c.url)
        io.execute {
            val tz = if (m != null) {
                val base = m.groupValues[1]
                tzCache[base] ?: (XtreamClient.serverTimezone(base, m.groupValues[2], m.groupValues[3]) ?: "").also { tzCache[base] = it }
            } else ""
            val u = c.catchupUrl(p.start, p.stop, tz)
            main.post {
                if (u == null) {
                    Toast.makeText(this, R.string.nazara_catchup_fail, Toast.LENGTH_LONG).show()
                } else {
                    play(Channel(c.name + " \u00b7 " + p.title, u, c.group, c.logo))
                }
            }
        }
    }

    private fun remind(c: Channel, p: Programme) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val ok = Reminder.schedule(this, c, p)
        Toast.makeText(
            this,
            if (ok) getString(R.string.nazara_rem_set, p.title) else getString(R.string.nazara_rem_past),
            Toast.LENGTH_LONG
        ).show()
    }

    // ------------------------------------------------ multi-view

    private fun openMultiView() {
        val list = adapter.currentItems()
            .filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
            .take(400)
        if (list.isEmpty()) {
            Toast.makeText(this, R.string.nazara_mv_none, Toast.LENGTH_SHORT).show()
            return
        }
        val i = Intent(this, MultiViewActivity::class.java)
        i.putExtra("names", list.map { it.name }.toTypedArray())
        i.putExtra("urls", list.map { it.url }.toTypedArray())
        startActivity(i)
    }

    // ------------------------------------------------ speed test, proxy settings, guide search

    private fun showSpeedTest() {
        val pad = Utils.convertDp(this, 20f)
        val tv = TextView(this)
        tv.textSize = 22f
        tv.setPadding(pad, pad, pad, pad)
        tv.text = getString(R.string.nazara_speed_running)
        val cancel = java.util.concurrent.atomic.AtomicBoolean(false)
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.nazara_menu_speedtest)
            .setView(tv)
            .setNegativeButton(android.R.string.cancel) { _, _ -> cancel.set(true) }
            .setOnCancelListener { cancel.set(true) }
            .show()
        io.execute {
            val res = SpeedTest.run(cancel) { mbps ->
                main.post { if (dlg.isShowing) tv.text = getString(R.string.nazara_speed_live, mbps) }
            }
            main.post {
                if (!dlg.isShowing) return@post
                if (res == null) {
                    tv.text = getString(R.string.nazara_speed_fail)
                    return@post
                }
                val verdict = when (SpeedTest.verdictKey(res.mbps)) {
                    4 -> R.string.nazara_speed_v4
                    3 -> R.string.nazara_speed_v3
                    2 -> R.string.nazara_speed_v2
                    1 -> R.string.nazara_speed_v1
                    else -> R.string.nazara_speed_v0
                }
                val ping = if (res.pingMs >= 0) res.pingMs.toString() + " ms" else "-"
                tv.text = getString(R.string.nazara_speed_result, res.mbps, ping, getString(verdict))
            }
        }
    }

    private fun showProxyDialog() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val pad = Utils.convertDp(this, 20f)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(pad, pad / 2, pad, 0)
        fun check(text: Int, key: String): CheckBox {
            val cb = CheckBox(this)
            cb.setText(text)
            cb.isChecked = prefs.getBoolean(key, false)
            box.addView(cb)
            return cb
        }
        val liveCb = check(R.string.nazara_proxy_live, StreamProxy.KEY_LIVE)
        val vodCb = check(R.string.nazara_proxy_vod, StreamProxy.KEY_VOD)
        val boostCb = check(R.string.nazara_net_boost, NazaraEnhance.KEY_BOOST)
        val info = TextView(this)
        info.setPadding(0, pad / 2, 0, 0)
        info.text = getString(R.string.nazara_proxy_info, (StreamProxy.cacheSize(this) / (1024 * 1024)).toInt())
        box.addView(info)
        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_menu_proxy)
            .setView(box)
            .setPositiveButton(R.string.nazara_save) { _, _ ->
                prefs.edit()
                    .putBoolean(StreamProxy.KEY_LIVE, liveCb.isChecked)
                    .putBoolean(StreamProxy.KEY_VOD, vodCb.isChecked)
                    .putBoolean(NazaraEnhance.KEY_BOOST, boostCb.isChecked)
                    .apply()
            }
            .setNeutralButton(R.string.nazara_proxy_clear) { _, _ ->
                StreamProxy.clearCache(this)
                Toast.makeText(this, R.string.nazara_proxy_cleared, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showEpgSearch() {
        if (epgUrlList.isEmpty()) {
            Toast.makeText(this, R.string.nazara_guide_none, Toast.LENGTH_SHORT).show()
            return
        }
        val input = EditText(this)
        input.hint = getString(R.string.nazara_epgsearch_hint)
        input.setSingleLine(true)
        val pad = Utils.convertDp(this, 20f)
        val box = android.widget.FrameLayout(this)
        box.setPadding(pad, pad / 2, pad, 0)
        box.addView(input)
        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_menu_epgsearch)
            .setView(box)
            .setPositiveButton(R.string.nazara_epgsearch_btn) { _, _ -> runEpgSearch(input.text.toString()) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun runEpgSearch(text: String) {
        val query = text.trim()
        if (query.isEmpty()) return
        Toast.makeText(this, R.string.nazara_guide_loading, Toast.LENGTH_SHORT).show()
        val urls = epgUrlList
        val chans = allChannels.filter { !it.url.startsWith(Channel.SERIES_PREFIX) }
        io.execute {
            val now = System.currentTimeMillis()
            val hits = epg.search(urls, chans, query, now, now + 48L * 3600 * 1000)
            main.post {
                if (isFinishing || isDestroyed) return@post
                if (hits.isEmpty()) {
                    Toast.makeText(this, R.string.nazara_epgsearch_none, Toast.LENGTH_LONG).show()
                    return@post
                }
                val fmt = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault())
                val items = hits.map { h ->
                    fmt.format(java.util.Date(h.second.start)) + "  " + h.second.title + "  \u00b7  " + h.first.name
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle(query)
                    .setItems(items) { _, w -> onProgramme(hits[w].first, hits[w].second) }
                    .show()
            }
        }
    }

    // ------------------------------------------------ DNS helper

    /**
     * Android's own "Private DNS" changes the DNS for the whole phone (the video player included), so this
     * only copies the provider's host name and opens the network settings. Nothing is routed through this app.
     */
    private fun showDnsDialog() {
        val names = arrayOf(
            "Google \u00b7 dns.google",
            "Cloudflare \u00b7 one.one.one.one",
            "Cloudflare Family (blocks adult sites) \u00b7 family.cloudflare-dns.com",
            "Quad9 (blocks harmful sites) \u00b7 dns.quad9.net",
            "AdGuard (blocks ads) \u00b7 dns.adguard-dns.com",
            "AdGuard Family \u00b7 family.adguard-dns.com"
        )
        val hosts = arrayOf(
            "dns.google", "one.one.one.one", "family.cloudflare-dns.com",
            "dns.quad9.net", "dns.adguard-dns.com", "family.adguard-dns.com"
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_dns_title)
            .setItems(names) { _, w ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("dns", hosts[w]))
                Toast.makeText(this, getString(R.string.nazara_dns_copied, hosts[w]), Toast.LENGTH_LONG).show()
                try {
                    startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                } catch (e: Exception) {
                    Toast.makeText(this, R.string.nazara_dns_fail, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------ backup / restore

    private fun writeBackup(uri: Uri) {
        io.execute {
            val ok = try {
                contentResolver.openOutputStream(uri)?.use { it.write(repo.exportJson().toByteArray(Charsets.UTF_8)) }
                true
            } catch (e: Exception) {
                false
            }
            main.post {
                Toast.makeText(this, if (ok) R.string.nazara_backup_ok else R.string.nazara_backup_fail, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun readBackup(uri: Uri) {
        io.execute {
            val text = try {
                contentResolver.openInputStream(uri)?.use { ins ->
                    val bytes = ins.readBytes()
                    if (bytes.size > 5 * 1024 * 1024) null else String(bytes, Charsets.UTF_8)
                }
            } catch (e: Exception) {
                null
            }
            val ok = text != null && repo.importJson(text)
            main.post {
                if (ok) {
                    Toast.makeText(this, R.string.nazara_restore_ok, Toast.LENGTH_LONG).show()
                    buildChips(Sources.DEFAULT_TAB)
                } else {
                    Toast.makeText(this, R.string.nazara_restore_bad, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ------------------------------------------------ parental control

    /** Runs [action] at once, or after the PIN when Kids mode is on. */
    private fun guarded(action: () -> Unit) {
        if (!parental.isKids()) {
            action()
            return
        }
        askPin(action)
    }

    private fun pinBox(hint: String): Pair<android.widget.FrameLayout, EditText> {
        val input = EditText(this)
        input.hint = hint
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val pad = Utils.convertDp(this, 20f)
        val box = android.widget.FrameLayout(this)
        box.setPadding(pad, pad / 2, pad, 0)
        box.addView(input)
        return Pair(box, input)
    }

    private fun askPin(onOk: () -> Unit) {
        val (box, input) = pinBox(getString(R.string.nazara_pin_title))
        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_pin_title)
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (parental.check(input.text.toString())) onOk()
                else Toast.makeText(this, R.string.nazara_pin_wrong, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun askNewPin(onPin: (String) -> Unit) {
        val (box, input) = pinBox(getString(R.string.nazara_pin_new))
        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_pin_new)
            .setView(box)
            .setPositiveButton(R.string.nazara_save) { _, _ ->
                val p = input.text.toString().trim()
                if (p.length >= 4) onPin(p)
                else Toast.makeText(this, R.string.nazara_pin_short, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showParentalDialog() {
        if (!parental.hasPin()) {
            askNewPin {
                parental.setPin(it)
                Toast.makeText(this, R.string.nazara_par_saved, Toast.LENGTH_SHORT).show()
                showParentalMenu()
            }
            return
        }
        askPin { showParentalMenu() }
    }

    private fun showParentalMenu() {
        val kids = parental.isKids()
        val items = arrayOf(
            getString(if (kids) R.string.nazara_par_kids_off else R.string.nazara_par_kids_on),
            getString(R.string.nazara_par_change),
            getString(R.string.nazara_par_words),
            getString(R.string.nazara_par_remove)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_par_title)
            .setItems(items) { _, w ->
                when (w) {
                    0 -> {
                        parental.setKids(!kids)
                        Toast.makeText(
                            this,
                            if (!kids) R.string.nazara_par_kids_on_msg else R.string.nazara_par_kids_off_msg,
                            Toast.LENGTH_LONG
                        ).show()
                        applyFilter()
                    }
                    1 -> askNewPin {
                        parental.setPin(it)
                        Toast.makeText(this, R.string.nazara_par_saved, Toast.LENGTH_SHORT).show()
                    }
                    2 -> showWordsDialog()
                    3 -> {
                        parental.removePin()
                        Toast.makeText(this, R.string.nazara_par_saved, Toast.LENGTH_SHORT).show()
                        applyFilter()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showWordsDialog() {
        val input = EditText(this)
        input.hint = getString(R.string.nazara_par_words_hint)
        input.setText(parental.customWords())
        val pad = Utils.convertDp(this, 20f)
        val box = android.widget.FrameLayout(this)
        box.setPadding(pad, pad / 2, pad, 0)
        box.addView(input)
        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_par_words)
            .setView(box)
            .setPositiveButton(R.string.nazara_save) { _, _ ->
                parental.setCustomWords(input.text.toString())
                Toast.makeText(this, R.string.nazara_par_saved, Toast.LENGTH_SHORT).show()
                applyFilter()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------- enhance dialog

    private fun showEnhanceDialog() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val view = layoutInflater.inflate(R.layout.dialog_enhance, null)
        val rg = view.findViewById<RadioGroup>(R.id.rg_preset)
        val tvB = view.findViewById<TextView>(R.id.tv_bright)
        val tvC = view.findViewById<TextView>(R.id.tv_contrast)
        val tvS = view.findViewById<TextView>(R.id.tv_sat)
        val sbB = view.findViewById<SeekBar>(R.id.sb_bright)
        val sbC = view.findViewById<SeekBar>(R.id.sb_contrast)
        val sbS = view.findViewById<SeekBar>(R.id.sb_sat)
        val cbLow = view.findViewById<CheckBox>(R.id.cb_low)

        val preset = prefs.getInt(NazaraEnhance.KEY_PRESET, NazaraEnhance.DEFAULT_PRESET)
        val d = NazaraEnhance.defaults(preset)
        bindSeek(sbB, tvB, getString(R.string.nazara_brightness), prefs.getInt(NazaraEnhance.KEY_BRIGHT, d.first))
        bindSeek(sbC, tvC, getString(R.string.nazara_contrast), prefs.getInt(NazaraEnhance.KEY_CONTRAST, d.second))
        bindSeek(sbS, tvS, getString(R.string.nazara_saturation), prefs.getInt(NazaraEnhance.KEY_SAT, d.third))
        cbLow.isChecked = prefs.getBoolean(NazaraEnhance.KEY_LOW, false)

        fun idFor(p: Int) = when (p) {
            NazaraEnhance.LIGHT -> R.id.rb_light
            NazaraEnhance.BALANCED -> R.id.rb_bal
            NazaraEnhance.QUALITY -> R.id.rb_q
            else -> R.id.rb_off
        }
        fun presetFor(id: Int) = when (id) {
            R.id.rb_light -> NazaraEnhance.LIGHT
            R.id.rb_bal -> NazaraEnhance.BALANCED
            R.id.rb_q -> NazaraEnhance.QUALITY
            else -> NazaraEnhance.OFF
        }
        rg.check(idFor(preset))
        rg.setOnCheckedChangeListener { _, id ->
            val dd = NazaraEnhance.defaults(presetFor(id))
            sbB.progress = dd.first + SEEK_OFFSET
            sbC.progress = dd.second + SEEK_OFFSET
            sbS.progress = dd.third + SEEK_OFFSET
            if (DeviceProfile.isLowEnd(this) && (id == R.id.rb_bal || id == R.id.rb_q)) {
                Toast.makeText(this, R.string.nazara_lowend_warn, Toast.LENGTH_LONG).show()
            }
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.nazara_menu_enhance)
            .setView(view)
            .setPositiveButton(R.string.nazara_save) { _, _ ->
                prefs.edit()
                    .putInt(NazaraEnhance.KEY_PRESET, presetFor(rg.checkedRadioButtonId))
                    .putInt(NazaraEnhance.KEY_BRIGHT, sbB.progress - SEEK_OFFSET)
                    .putInt(NazaraEnhance.KEY_CONTRAST, sbC.progress - SEEK_OFFSET)
                    .putInt(NazaraEnhance.KEY_SAT, sbS.progress - SEEK_OFFSET)
                    .putBoolean(NazaraEnhance.KEY_LOW, cbLow.isChecked)
                    .apply()
                Toast.makeText(this, R.string.nazara_enhance_saved, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun bindSeek(sb: SeekBar, label: TextView, name: String, value: Int) {
        sb.max = SEEK_OFFSET * 2
        sb.progress = value + SEEK_OFFSET
        label.text = "$name: $value"
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                label.text = "$name: ${p - SEEK_OFFSET}"
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    companion object {
        private const val AUTO_CHECK_MAX = 1500
        private const val MAX_IMPORT = 30 * 1024 * 1024
        private const val SEEK_OFFSET = 30
    }
}
