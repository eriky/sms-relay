package dev.thedutch.smsrelay

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.SmsManager
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var root: View
    private lateinit var number: EditText
    private lateinit var saveNumber: Button

    /** Which chat rows are on screen, so a tick does not rebuild the list mid-animation. */
    private var shownChats = ""
    private var tab = 0

    /** What the search fields of the whitelist and the history hold. */
    private var query = ""
    private var logQuery = ""
    private var logFilter = LogFilter.ALL
    private var logShown = LOG_PAGE
    private var showAllChats = false

    /** What the "add a chat" dialog held when it made way for the contact picker. */
    private var typedName = ""

    /** The apps whose chats are all listed, not only the ones that are on. */
    private val expanded = HashSet<String>()

    /**
     * The entries that were on when the screen opened. They are listed first. The set is not
     * updated while the screen is open, so a row does not jump away under the finger.
     */
    private var pinned: Set<String> = emptySet()

    private val icons = HashMap<String, Drawable?>()

    // Kept in a field: SharedPreferences only holds a weak reference to its listeners.
    private val onChange = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        root.removeCallbacks(renderLater)
        root.post(renderLater)
    }
    private val renderLater = Runnable { render() }

    /** Applies the chosen appearance before any view is made; "system" leaves the phone's setting. */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        val night = when (Store.get(newBase).theme) {
            Store.THEME_LIGHT -> Configuration.UI_MODE_NIGHT_NO
            Store.THEME_DARK -> Configuration.UI_MODE_NIGHT_YES
            else -> return
        }
        applyOverrideConfiguration(Configuration().apply {
            uiMode = (newBase.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store.get(this)
        root = findViewById(R.id.root)

        val tabs = findViewById<LinearLayout>(R.id.tabs)
        for ((index, label) in TAB_LABELS.withIndex()) {
            // An icon on a pill with its label underneath, as in a standard bottom navigation bar.
            val view = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                contentDescription = getString(label)
                setOnClickListener { showTab(index) }
            }
            view.addView(
                ImageView(this).apply {
                    setImageResource(TAB_ICONS[index])
                    scaleType = ImageView.ScaleType.CENTER
                },
                LinearLayout.LayoutParams(dp(64), dp(32)),
            )
            view.addView(
                styled(R.style.Text).apply {
                    setText(label)
                    textSize = 12f
                    gravity = android.view.Gravity.CENTER
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(4) },
            )
            tabs.addView(view, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
        showTab(savedInstanceState?.getInt(STATE_TAB) ?: 0)

        findViewById<View>(R.id.hero).setOnClickListener {
            store.enabled = !store.enabled
            ForwardTile.refresh(this)
        }

        number = findViewById(R.id.number)
        saveNumber = findViewById(R.id.save_number)
        number.setText(store.number)
        number.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) {
                val changed = s.toString().trim() != store.number
                saveNumber.visibility = if (changed) View.VISIBLE else View.GONE
            }

            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
        })
        number.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) saveNumber()
            action == EditorInfo.IME_ACTION_DONE
        }
        saveNumber.setOnClickListener { saveNumber() }

        findViewById<Button>(R.id.limit_minus).setOnClickListener { changeLimit(-1) }
        findViewById<Button>(R.id.limit_plus).setOnClickListener { changeLimit(+1) }
        findViewById<Button>(R.id.limit_reset).setOnClickListener {
            store.resetCount()
            ForwardTile.refresh(this)
        }

        findViewById<Button>(R.id.grant_access).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        findViewById<Button>(R.id.grant_sms).setOnClickListener {
            requestPermissions(arrayOf(Manifest.permission.SEND_SMS), 1)
        }
        findViewById<View>(R.id.calls_row).setOnClickListener {
            when {
                store.missedCalls -> store.missedCalls = false
                MissedCalls.canRead(this) -> MissedCalls.enable(this)
                else -> requestPermissions(arrayOf(Manifest.permission.READ_CALL_LOG), REQUEST_CALL_LOG)
            }
        }
        findViewById<Button>(R.id.clear_log).setOnClickListener { store.clearLog() }

        findViewById<EditText>(R.id.search).addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) {
                query = s.toString().trim()
                renderChats()
            }

            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
        })
        findViewById<EditText>(R.id.search_log).addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) {
                logQuery = s.toString().trim()
                logShown = LOG_PAGE
                renderLog()
            }

            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
        })
        findViewById<Button>(R.id.more_chats).setOnClickListener {
            showAllChats = true
            renderChats()
        }
        findViewById<Button>(R.id.add_chat).setOnClickListener { addChat(query) }
        findViewById<Button>(R.id.hidden_apps).setOnClickListener {
            val apps = store.hidden().toList().sortedBy { it.second.lowercase() }
            AlertDialog.Builder(this)
                .setTitle(R.string.hidden_title)
                .setItems(apps.map { it.second }.toTypedArray()) { _, which -> store.showApp(apps[which].first) }
                .setNegativeButton(R.string.close, null)
                .show()
        }
        findViewById<Button>(R.id.area_here).setOnClickListener {
            if (Area.canUse(this)) setAreaHere()
            else requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQUEST_LOCATION,
            )
        }
        findViewById<Button>(R.id.area_remove).setOnClickListener {
            Area.remove(this)
            render()
        }
        findViewById<Button>(R.id.area_background).setOnClickListener { askBackgroundLocation() }
        findViewById<View>(R.id.summary_row).setOnClickListener {
            if (store.arrivalSummary) store.arrivalSummary = false else ArrivalSummary.enable(this)
        }
        val radii = findViewById<LinearLayout>(R.id.area_radii)
        for (meters in Area.RADII) {
            val chip = chip(if (meters >= 1000) "${meters / 1000} km" else "$meters m")
            chip.setOnClickListener {
                Area.setRadius(this, meters)
                render()
            }
            radii.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(8) })
        }

        val themes = findViewById<LinearLayout>(R.id.theme_chips)
        for ((value, label) in THEMES) {
            val chip = chip(getString(label))
            select(chip, store.theme == value)
            chip.setOnClickListener {
                if (store.theme != value) {
                    store.theme = value
                    recreate()
                }
            }
            themes.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(8) })
        }

        findViewById<Button>(R.id.more_log).setOnClickListener {
            logShown += LOG_PAGE
            renderLog()
        }
        val chips = findViewById<LinearLayout>(R.id.log_chips)
        for (filter in LogFilter.values()) {
            val chip = chip(getString(filter.label))
            chip.setOnClickListener {
                logFilter = filter
                logShown = LOG_PAGE
                renderLog()
            }
            chips.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(8) })
        }

        val addTile = findViewById<Button>(R.id.add_tile)
        if (Build.VERSION.SDK_INT >= 33) {
            addTile.visibility = View.VISIBLE
            addTile.setOnClickListener {
                // Android shows its own dialog; it does nothing if the tile is already there.
                getSystemService(StatusBarManager::class.java).requestAddTileService(
                    ComponentName(this, ForwardTile::class.java),
                    getString(R.string.tile_label),
                    Icon.createWithResource(this, R.drawable.ic_tile),
                    mainExecutor,
                ) {}
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, tab)
    }

    private fun showTab(index: Int) {
        tab = index
        val tabs = findViewById<LinearLayout>(R.id.tabs)
        for ((i, page) in PAGES.withIndex()) {
            val selected = i == index
            findViewById<View>(page).visibility = if (selected) View.VISIBLE else View.GONE
            val item = tabs.getChildAt(i) as LinearLayout
            item.isSelected = selected
            val color = getColor(if (selected) R.color.text else R.color.muted)
            (item.getChildAt(0) as ImageView).apply {
                setColorFilter(color)
                background = if (!selected) null else GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(getColor(R.color.accent) and 0x00FFFFFF or 0x55000000)
                }
            }
            (item.getChildAt(1) as TextView).apply {
                setTextColor(color)
                typeface = resources.getFont(if (selected) R.font.plex_semibold else R.font.plex_regular)
            }
        }
        // Leave a text field of the page that just went away.
        root.requestFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
    }

    override fun onResume() {
        super.onResume()
        // Picks up a permission granted in system settings while the app was away.
        Area.watch(this)
        pinned = store.chats().filter { it.allowed }.map { it.key }.toSet()
        store.prefs.registerOnSharedPreferenceChangeListener(onChange)
        render()
    }

    override fun onPause() {
        store.prefs.unregisterOnSharedPreferenceChangeListener(onChange)
        super.onPause()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        if (code == REQUEST_CALL_LOG && MissedCalls.canRead(this)) MissedCalls.enable(this)
        if (code == REQUEST_LOCATION && Area.canUse(this)) setAreaHere()
        if (code == REQUEST_BACKGROUND_LOCATION) Area.watch(this)
        render()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CONTACT) return
        // The picker lends access to the one contact that was picked: no contacts permission needed.
        val picked = data?.data?.takeIf { resultCode == RESULT_OK }?.let { uri ->
            runCatching {
                contentResolver.query(uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
        }
        addChat(picked ?: typedName)
    }

    private fun setAreaHere() {
        val button = findViewById<Button>(R.id.area_here)
        button.isEnabled = false
        button.setText(R.string.area_finding)
        Area.currentLocation(this) { location ->
            button.isEnabled = true
            if (location == null) {
                Toast.makeText(this, R.string.area_no_fix, Toast.LENGTH_LONG).show()
            } else {
                Area.set(this, location.latitude, location.longitude)
                if (!Area.canUseInBackground(this)) askBackgroundLocation()
            }
            render()
        }
    }

    /** On Android 11 and later this opens the app's location settings instead of a dialog. */
    private fun askBackgroundLocation() {
        if (Build.VERSION.SDK_INT >= 29) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQUEST_BACKGROUND_LOCATION)
        }
    }

    private fun renderArea() {
        val center = store.area()
        val status = findViewById<TextView>(R.id.area_status)
        status.text = if (center == null) {
            getString(R.string.area_none)
        } else {
            val where = String.format(java.util.Locale.ROOT, "%.4f, %.4f", center.first, center.second)
            getString(R.string.area_set, where, store.areaRadius) + "\n" +
                getString(if (store.areaInside) R.string.area_inside else R.string.area_outside)
        }
        val here = findViewById<Button>(R.id.area_here)
        if (here.isEnabled) here.setText(R.string.area_use_here)
        val radii = findViewById<LinearLayout>(R.id.area_radii)
        radii.visibility = if (center == null) View.GONE else View.VISIBLE
        for ((index, meters) in Area.RADII.withIndex()) {
            select(radii.getChildAt(index) as TextView, store.areaRadius == meters)
        }
        findViewById<View>(R.id.summary_row).visibility = if (center == null) View.GONE else View.VISIBLE
        findViewById<Switch>(R.id.summary_switch).isChecked = store.arrivalSummary
        findViewById<View>(R.id.area_remove).visibility = if (center == null) View.GONE else View.VISIBLE
        findViewById<View>(R.id.area_warning).visibility =
            if (center != null && !Area.canUseInBackground(this)) View.VISIBLE else View.GONE
    }

    private fun saveNumber() {
        store.number = number.text.toString()
        saveNumber.visibility = View.GONE
        number.clearFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(number.windowToken, 0)
    }

    private fun changeLimit(by: Int) {
        store.dailyLimit = (store.dailyLimit + by).coerceIn(0, MAX_LIMIT)
        ForwardTile.refresh(this)
    }

    private fun render() {
        val hasAccess = getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(this, MessageListener::class.java))
        findViewById<View>(R.id.access_box).visibility = if (hasAccess) View.GONE else View.VISIBLE
        findViewById<View>(R.id.sms_box).visibility =
            if (Forwarder.canSendSms(this)) View.GONE else View.VISIBLE

        renderHero()
        renderArea()
        findViewById<TextView>(R.id.limit_value).text = store.dailyLimit.toString()
        findViewById<View>(R.id.limit_reset).visibility =
            if (store.sentToday() > 0) View.VISIBLE else View.GONE
        findViewById<Switch>(R.id.calls_switch).isChecked = store.missedCalls && MissedCalls.canRead(this)
        renderChats()
        renderLog()
    }

    private fun renderHero() {
        val on = store.enabled
        val sent = store.sentToday()
        val limit = store.dailyLimit
        val atLimit = sent >= limit

        val hero = findViewById<View>(R.id.hero)
        hero.setBackgroundResource(if (on) R.drawable.hero_on else R.drawable.hero_off)
        val strong = getColor(if (on) R.color.on_hero else R.color.text)
        val soft = getColor(if (on) R.color.on_hero_muted else R.color.muted)

        val state = findViewById<TextView>(R.id.hero_state)
        state.setTextColor(strong)
        state.setText(
            when {
                !on -> R.string.state_paused
                atLimit -> R.string.state_limit
                else -> R.string.state_on
            }
        )
        findViewById<TextView>(R.id.hero_label).setTextColor(soft)

        val count = findViewById<TextView>(R.id.hero_count)
        count.setTextColor(soft)
        count.text = when {
            !on -> getString(R.string.count_paused, sent, limit)
            atLimit -> getString(R.string.count_limit, sent, limit)
            store.number.isBlank() -> getString(R.string.count_no_number)
            else -> getString(R.string.count_on, sent, limit)
        }
        hero.contentDescription = "${state.text}. ${count.text}"

        findViewById<Switch>(R.id.enabled).isChecked = on
        findViewById<PipMeter>(R.id.meter).set(
            total = limit,
            used = sent,
            filledColor = getColor(if (on) R.color.on_hero else R.color.muted),
            emptyColor = getColor(if (on) R.color.on_hero_faint else R.color.border),
        )
    }

    private fun matches(query: String, vararg fields: String): Boolean =
        query.isEmpty() || fields.any { it.contains(query, ignoreCase = true) }

    /** One line of the whitelist: an app that holds several chats, or a single entry. */
    private sealed class Row {
        data class App(val pkg: String, val name: String, val total: Int, val on: Int, val open: Boolean) : Row()
        data class Entry(val chat: Chat, val child: Boolean) : Row()

        /** A chat that was added by name and has not sent anything yet. */
        data class Waiting(val name: String) : Row()
    }

    private fun renderChats() {
        val list = findViewById<LinearLayout>(R.id.chats)
        val hiddenApps = store.hidden()
        val hiddenButton = findViewById<Button>(R.id.hidden_apps)
        hiddenButton.visibility = if (hiddenApps.isEmpty()) View.GONE else View.VISIBLE
        hiddenButton.text = getString(R.string.hidden_apps, hiddenApps.size)

        val all = store.chats().filter { Rules.packageOf(it.key) !in hiddenApps }
        // Sorted before grouping, so an app with something switched on comes first.
        val groups = all
            .sortedWith(compareByDescending<Chat> { it.key in pinned }.thenByDescending { it.lastTime })
            .filter { matches(query, it.name, it.source, it.lastText) }
            .groupBy { Rules.packageOf(it.key) }
        val searching = query.isNotEmpty()

        val waiting = store.expected()
        val rows = ArrayList<Row>()
        waiting.filter { matches(query, it) }.forEach { rows += Row.Waiting(it) }
        var offApps = 0
        var more = 0
        for ((pkg, chats) in groups) {
            val active = chats.any { it.allowed || it.key in pinned }
            // Without a search, only the first few apps with nothing switched on are listed.
            if (!active && !searching && !showAllChats && offApps++ >= OFF_SHOWN) {
                more++
                continue
            }
            val single = chats.singleOrNull()
            if (single != null && single.app) {
                rows += Row.Entry(single, child = false)
                continue
            }
            val open = searching || pkg in expanded
            rows += Row.App(pkg, chats.first().source, chats.count { !it.app }, chats.count { it.allowed }, open)
            // A closed app still shows the chats that are on.
            chats.filter { open || it.allowed || it.key in pinned }
                .forEach { rows += Row.Entry(it, child = true) }
        }

        val empty = findViewById<TextView>(R.id.no_chats)
        empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        empty.setText(if (all.isEmpty() && waiting.isEmpty()) R.string.no_chats else R.string.no_match)
        findViewById<TextView>(R.id.chats_count).text =
            if (all.isEmpty() && waiting.isEmpty()) "" else getString(
                R.string.chats_count,
                // A chat that is being waited for is on, like its row shows.
                all.count { it.allowed } + waiting.size,
                all.size + waiting.size,
            )
        val moreButton = findViewById<Button>(R.id.more_chats)
        moreButton.visibility = if (more > 0) View.VISIBLE else View.GONE
        moreButton.text = resources.getQuantityString(R.plurals.more_chats, more, more)

        // Everything a row shows except its switch, which is already in the right position.
        val shown = rows.joinToString("|") { row ->
            when (row) {
                is Row.App -> "$row:$searching"
                is Row.Entry -> with(row.chat) { "$key:$name:${lastTime / 60_000}:$lastText:$filters:${row.child}" }
                is Row.Waiting -> "$row"
            }
        }
        if (shown == shownChats && list.childCount == rows.size * 2 - 1) return
        shownChats = shown

        list.removeAllViews()
        for ((index, row) in rows.withIndex()) {
            if (index > 0) list.addView(divider())
            list.addView(
                when (row) {
                    is Row.App -> appRow(list, row, searching)
                    is Row.Entry -> chatRow(list, row.chat, row.child)
                    is Row.Waiting -> waitingRow(list, row.name)
                }
            )
        }
    }

    private fun appRow(list: LinearLayout, app: Row.App, searching: Boolean): View {
        val row = layoutInflater.inflate(R.layout.row_app, list, false)
        row.findViewById<ImageView>(R.id.icon).setImageDrawable(iconFor(app.pkg))
        row.findViewById<TextView>(R.id.name).text = app.name
        row.findViewById<TextView>(R.id.meta).text =
            resources.getQuantityString(R.plurals.group_meta, app.total, app.total, app.on)
        val toggle = row.findViewById<TextView>(R.id.toggle)
        // A search already lists every match, so there is nothing to open or close.
        toggle.visibility = if (searching) View.GONE else View.VISIBLE
        toggle.setText(if (app.open) R.string.group_close else R.string.group_open)
        row.setOnClickListener {
            if (!expanded.remove(app.pkg)) expanded += app.pkg
            renderChats()
        }
        row.setOnLongClickListener {
            confirmHide(app.pkg, app.name)
            true
        }
        return row
    }

    private fun chatRow(list: LinearLayout, chat: Chat, child: Boolean): View {
        val row = layoutInflater.inflate(R.layout.row_chat, list, false)
        val badge = row.findViewById<TextView>(R.id.badge)
        val icon = if (child) null else iconFor(Rules.packageOf(chat.key))
        when {
            // A chat sits under its app's row; the empty space indents it.
            child -> badge.visibility = View.INVISIBLE
            icon != null -> {
                badge.visibility = View.GONE
                row.findViewById<ImageView>(R.id.icon).apply {
                    visibility = View.VISIBLE
                    setImageDrawable(icon)
                }
            }
            else -> {
                val (short, color) = badgeFor(chat.source)
                badge.text = short
                badge.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(getColor(color))
                }
            }
        }
        // Under its app's row, the entry for the app itself holds whatever is not a chat.
        row.findViewById<TextView>(R.id.name).text =
            if (child && chat.app) getString(R.string.other_notifications) else chat.name
        val kind = getString(if (chat.group) R.string.kind_group else R.string.kind_person)
        row.findViewById<TextView>(R.id.meta).text = when {
            chat.app -> getString(R.string.app_meta, ago(chat.lastTime))
            child -> getString(R.string.child_meta, kind, ago(chat.lastTime))
            else -> getString(R.string.chat_meta, chat.source, kind, ago(chat.lastTime))
        }
        row.findViewById<TextView>(R.id.preview).text = chat.lastText
        val filters = row.findViewById<TextView>(R.id.filters)
        if (chat.filters.isNotEmpty()) {
            filters.visibility = View.VISIBLE
            filters.text = getString(R.string.filters_line, chat.filters.joinToString(", "))
            filters.setOnClickListener { editFilters(chat.key, chat.lastText) }
        }
        row.setOnLongClickListener {
            editFilters(chat.key, chat.lastText)
            true
        }
        val allowed = row.findViewById<Switch>(R.id.allowed)
        allowed.isChecked = chat.allowed
        row.contentDescription = chat.name
        row.setOnClickListener {
            allowed.isChecked = !allowed.isChecked
            store.setAllowed(chat.key, allowed.isChecked)
        }
        return row
    }

    /** Looks like a chat that is on; tapping it offers to take it off the list again. */
    private fun waitingRow(list: LinearLayout, name: String): View {
        val row = layoutInflater.inflate(R.layout.row_chat, list, false)
        row.findViewById<TextView>(R.id.badge).apply {
            text = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(getColor(R.color.badge_other))
            }
        }
        row.findViewById<TextView>(R.id.name).text = name
        val meta = row.findViewById<TextView>(R.id.meta)
        meta.setText(R.string.waiting_meta)
        row.findViewById<View>(R.id.preview).visibility = View.GONE
        row.findViewById<Switch>(R.id.allowed).isChecked = true
        row.contentDescription = "$name. ${meta.text}"
        val ask = {
            AlertDialog.Builder(this)
                .setTitle(name)
                .setMessage(R.string.waiting_explain)
                .setPositiveButton(R.string.waiting_remove) { _, _ -> store.removeExpected(name) }
                .setNegativeButton(R.string.close, null)
                .show()
        }
        row.setOnClickListener { ask() }
        row.setOnLongClickListener {
            ask()
            true
        }
        return row
    }

    /**
     * Asks for the name of a chat that has not sent anything since the app was installed, so it
     * can be switched on ahead of its first message.
     */
    private fun addChat(prefill: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        box.addView(styled(R.style.Text).apply { setText(R.string.add_chat_explain) })
        val field = EditText(this).apply {
            setHint(R.string.add_chat_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or
                InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(prefill)
            setSelection(text.length)
        }
        box.addView(field)

        AlertDialog.Builder(this)
            .setTitle(R.string.add_chat)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.add_chat_add) { _, _ -> addByName(field.text.toString()) }
            .setNegativeButton(R.string.close, null)
            // The contact's name is the name a messaging app shows, without the risk of a typo.
            .setNeutralButton(R.string.add_chat_contact) { _, _ ->
                typedName = field.text.toString()
                try {
                    startActivityForResult(
                        Intent(Intent.ACTION_PICK, ContactsContract.Contacts.CONTENT_URI),
                        REQUEST_CONTACT,
                    )
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(this, R.string.add_chat_no_contacts, Toast.LENGTH_LONG).show()
                    addChat(typedName)
                }
            }
            .show()
    }

    private fun addByName(typed: String) {
        val name = typed.trim()
        if (name.isEmpty()) return
        val hiddenApps = store.hidden()
        // A chat that is already listed will not send a first message again: switch it on now.
        val known = store.chats().filter {
            !it.app && Rules.packageOf(it.key) !in hiddenApps && Rules.sameName(name, it.name)
        }
        if (known.isEmpty()) {
            store.addExpected(name)
        } else {
            known.forEach { store.setAllowed(it.key, true) }
            Toast.makeText(this, getString(R.string.add_chat_known, known.first().name), Toast.LENGTH_LONG).show()
        }
        // The search is often what failed to find the chat; it must not hide the new row too.
        findViewById<EditText>(R.id.search).setText("")
    }

    private fun confirmHide(pkg: String, name: String) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.hide_title, name))
            .setMessage(R.string.hide_explain)
            .setPositiveButton(R.string.hide_app) { _, _ ->
                store.hideApp(pkg, name)
                Toast.makeText(this, getString(R.string.hide_done, name), Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun renderLog() {
        val chips = findViewById<LinearLayout>(R.id.log_chips)
        for ((index, filter) in LogFilter.values().withIndex()) {
            select(chips.getChildAt(index) as TextView, filter == logFilter)
        }

        val hiddenApps = store.hidden()
        val all = store.log().filter { Rules.packageOf(it.key) !in hiddenApps }
        val on = store.chats().filter { it.allowed }.map { it.key }.toSet()
        val found = all.filter { entry ->
            matches(logQuery, entry.chat, entry.sender, entry.text, entry.source) && when (logFilter) {
                LogFilter.ALL -> true
                // These have no whitelist entry; their own switch was on when they were logged.
                // Entries logged by older versions have no key either, and are left out.
                LogFilter.ON -> entry.key in on || entry.source == Forwarder.SOURCE_CALL ||
                    entry.source == Forwarder.SOURCE_AREA || entry.source == Forwarder.SOURCE_OWN
                LogFilter.SENT -> entry.outcome == Outcome.SENT || entry.outcome == Outcome.SENDING
            }
        }
        val entries = found.take(logShown)

        val empty = findViewById<TextView>(R.id.no_log)
        empty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        empty.setText(if (all.isEmpty()) R.string.no_log else R.string.no_match)
        chips.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        findViewById<View>(R.id.clear_log).visibility =
            if (all.isEmpty()) View.INVISIBLE else View.VISIBLE
        findViewById<View>(R.id.more_log).visibility =
            if (found.size > entries.size) View.VISIBLE else View.GONE

        val list = findViewById<LinearLayout>(R.id.log)
        list.removeAllViews()
        for ((index, entry) in entries.withIndex()) {
            if (index > 0) list.addView(divider())
            val row = layoutInflater.inflate(R.layout.row_log, list, false)
            iconFor(Rules.packageOf(entry.key))?.let {
                row.findViewById<ImageView>(R.id.icon).apply {
                    visibility = View.VISIBLE
                    setImageDrawable(it)
                }
            }
            row.findViewById<TextView>(R.id.from).text =
                if (entry.sender.isNotBlank() && entry.sender != entry.chat) "${entry.chat} / ${entry.sender}"
                else entry.chat
            row.findViewById<TextView>(R.id.time).text =
                DateUtils.formatDateTime(
                    this,
                    entry.at,
                    if (DateUtils.isToday(entry.at)) DateUtils.FORMAT_SHOW_TIME
                    else DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL,
                )
            row.findViewById<TextView>(R.id.text).text = entry.text

            val color = getColor(colorFor(entry.outcome))
            val outcome = row.findViewById<TextView>(R.id.outcome)
            outcome.text =
                detailOf(entry).let { if (it.isBlank()) labelOf(entry.outcome) else "${labelOf(entry.outcome)}: $it" }
            outcome.setTextColor(color)
            outcome.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(color and 0x00FFFFFF or 0x24000000)
            }
            if (entry.key.isNotEmpty()) {
                row.setBackgroundResource(R.drawable.row_touch)
                row.setOnClickListener { editFilters(entry.key, "${entry.sender} ${entry.text}") }
            }
            list.addView(row)
        }
    }

    private fun labelOf(outcome: Outcome): String = getString(
        when (outcome) {
            Outcome.SENDING -> R.string.outcome_sending
            Outcome.SENT -> R.string.outcome_sent
            Outcome.FAILED -> R.string.outcome_failed
            Outcome.NOT_ALLOWED -> R.string.outcome_not_allowed
            Outcome.FILTERED -> R.string.outcome_filtered
            Outcome.LIMIT_REACHED -> R.string.outcome_limit
            Outcome.NO_NUMBER -> R.string.outcome_no_number
            Outcome.PAUSED -> R.string.outcome_paused
            Outcome.NO_PERMISSION -> R.string.outcome_no_permission
            Outcome.AREA_ON -> R.string.outcome_area_on
            Outcome.AREA_OFF -> R.string.outcome_area_off
        }
    )

    /** A send failure is stored as the radio's code; anything else is shown as it was stored. */
    private fun detailOf(entry: LogEntry): String {
        val code = entry.detail.removePrefix(Forwarder.FAILURE_PREFIX)
        if (code == entry.detail) return entry.detail
        return when (code.toIntOrNull()) {
            SmsManager.RESULT_ERROR_NO_SERVICE -> getString(R.string.fail_no_service)
            SmsManager.RESULT_ERROR_RADIO_OFF -> getString(R.string.fail_radio_off)
            SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> getString(R.string.fail_limit)
            else -> getString(R.string.fail_other, code)
        }
    }

    /** The launcher icon of an app, or null when it cannot be found. */
    private fun iconFor(pkg: String): Drawable? {
        if (pkg.isEmpty()) return null
        if (!icons.containsKey(pkg)) {
            icons[pkg] = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()
        }
        // Each view gets its own copy: one drawable cannot be drawn at two sizes.
        val icon = icons[pkg] ?: return null
        return icon.constantState?.newDrawable(resources) ?: icon
    }

    /**
     * Shows the filters of one whitelist entry. The words of [sample], an earlier notification,
     * are offered as buttons, so a filter takes one tap instead of typing.
     */
    private fun editFilters(key: String, sample: String) {
        val chat = store.chat(key) ?: return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        box.addView(styled(R.style.Text).apply { text = getString(R.string.filter_explain, chat.name) })

        val field = EditText(this).apply {
            setHint(R.string.filter_hint)
            setSingleLine()
        }
        box.addView(field)

        val words = Rules.filterWords(sample)
        if (words.isNotEmpty()) {
            box.addView(styled(R.style.Text_Label).apply { setText(R.string.filter_words) }, spaced())
            val flow = FlowLayout(this)
            for (word in words) {
                flow.addView(chip(word).apply {
                    setOnClickListener {
                        field.setText(word)
                        field.setSelection(word.length)
                    }
                })
            }
            box.addView(flow, spaced(8))
        }

        if (chat.filters.isNotEmpty()) {
            box.addView(styled(R.style.Text_Label).apply { setText(R.string.filter_current) }, spaced())
            val flow = FlowLayout(this)
            for (filter in chat.filters) {
                flow.addView(chip(getString(R.string.filter_remove, filter)).apply {
                    setOnClickListener {
                        store.removeFilter(key, filter)
                        visibility = View.GONE
                    }
                })
            }
            box.addView(flow, spaced(8))
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.filter_title)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.filter_add) { _, _ -> store.addFilter(key, field.text.toString()) }
            .setNegativeButton(R.string.close, null)
            .setNeutralButton(R.string.hide_app) { _, _ -> confirmHide(Rules.packageOf(key), chat.source) }
            .show()
    }

    private fun styled(style: Int): TextView = TextView(this, null, 0, style)

    private fun chip(label: String): TextView = styled(R.style.Text).apply {
        text = label
        minHeight = dp(40)
        gravity = android.view.Gravity.CENTER_VERTICAL
        setPadding(dp(14), 0, dp(14), 0)
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(getColor(R.color.surface2))
            setStroke(dp(1), getColor(R.color.border))
        }
    }

    private fun select(chip: TextView, on: Boolean) {
        chip.setTextColor(getColor(if (on) R.color.on_hero else R.color.text))
        chip.background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(getColor(if (on) R.color.accent else R.color.surface2))
            setStroke(dp(1), getColor(if (on) R.color.accent else R.color.border))
        }
    }

    private fun spaced(top: Int = 20) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun divider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
        }
        setBackgroundColor(getColor(R.color.border))
    }

    private fun badgeFor(source: String): Pair<String, Int> = when (source) {
        "WhatsApp" -> "WA" to R.color.badge_whatsapp
        "Signal" -> "SG" to R.color.badge_signal
        else -> source.take(1).uppercase() to R.color.badge_other
    }

    private fun colorFor(outcome: Outcome): Int = when (outcome) {
        Outcome.SENT, Outcome.SENDING, Outcome.AREA_ON -> R.color.ok
        Outcome.LIMIT_REACHED -> R.color.warn
        Outcome.FAILED, Outcome.NO_PERMISSION, Outcome.NO_NUMBER -> R.color.problem
        Outcome.NOT_ALLOWED, Outcome.PAUSED, Outcome.FILTERED, Outcome.AREA_OFF -> R.color.quiet
    }

    private fun ago(time: Long): CharSequence =
        DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private enum class LogFilter(val label: Int) {
        ALL(R.string.log_all),
        ON(R.string.log_on),
        SENT(R.string.log_sent),
    }

    private companion object {
        const val STATE_TAB = "tab"
        val THEMES = listOf(
            Store.THEME_SYSTEM to R.string.theme_system,
            Store.THEME_LIGHT to R.string.theme_light,
            Store.THEME_DARK to R.string.theme_dark,
        )
        val PAGES = intArrayOf(R.id.page_forward, R.id.page_whitelist, R.id.page_history)
        val TAB_ICONS = intArrayOf(R.drawable.ic_tab_forward, R.drawable.ic_tab_whitelist, R.drawable.ic_tab_history)
        val TAB_LABELS = intArrayOf(R.string.tab_forward, R.string.tab_whitelist, R.string.tab_history)
        const val OFF_SHOWN = 8
        const val LOG_PAGE = 30
        const val MAX_LIMIT = 99
        const val REQUEST_CALL_LOG = 2
        const val REQUEST_LOCATION = 3
        const val REQUEST_BACKGROUND_LOCATION = 4
        const val REQUEST_CONTACT = 5
    }
}
