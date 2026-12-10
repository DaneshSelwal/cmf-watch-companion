package io.github.daneshselwal.cmfcompanion.sync

import android.content.Context
import io.github.daneshselwal.cmfcompanion.ble.WatchConnection
import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import io.github.daneshselwal.cmfcompanion.protocol.Extras
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Read-first sync for the watch's extra features. The screens first read what the watch has
 * ([read]), show it, and only send something when the user changes it. Every reply is logged.
 * The last reading is kept, so screens have something to show while the watch is away.
 */
object ExtrasSync {
    data class Snapshot(
        val readAt: Long = 0,
        val dnd: Boolean? = null,
        val vitality: Boolean? = null,
        val sportDetect: Boolean? = null,
        val voiceButton: Boolean? = null,
        val sleepTarget: Int? = null,
        val sports: List<Int>? = null,
        val cities: List<Int>? = null,
        val replies: List<String>? = null,
        val todos: List<Extras.Todo>? = null,
        val cards: Extras.Cards? = null,
        val women: Extras.WomenHealth? = null,
    )

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state
    private var loaded = false

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Load the last reading from storage (once). */
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val s = ctx.getSharedPreferences("watch_extras", Context.MODE_PRIVATE).getString("snapshot", null) ?: return
        _state.value = runCatching { fromJson(JSONObject(s)) }.getOrDefault(Snapshot())
    }

    private fun save(ctx: Context, s: Snapshot) {
        _state.value = s
        ctx.getSharedPreferences("watch_extras", Context.MODE_PRIVATE).edit().putString("snapshot", toJson(s).toString()).apply()
    }

    private suspend fun <T> ask(c: WatchConnection, label: String, cmd: Cmd, payload: ByteArray, reply: Cmd, parse: (ByteArray) -> T?): T? =
        try {
            val m = c.request(cmd, payload, reply)
            AppLog.add("read $label: ${hex(m.payload).take(120)}")
            parse(m.payload).also { if (it == null) AppLog.add("read $label: reply not understood") }
        } catch (e: Exception) {
            AppLog.add("read $label failed: ${e.message}")
            null
        }

    /** Read every extra feature from the watch (about 10 short questions). */
    suspend fun read(ctx: Context): Snapshot = WatchLink.use { c ->
        val old = _state.value
        val s = Snapshot(
            readAt = System.currentTimeMillis() / 1000,
            dnd = ask(c, "do not disturb", Cmd.DO_NOT_DISTURB_GET, ByteArray(0), Cmd.DO_NOT_DISTURB, Extras::dndReply) ?: old.dnd,
            vitality = ask(c, "vitality", Cmd.VITALITY, Extras.GET, Cmd.VITALITY_RET, Extras::flagReply) ?: old.vitality,
            sportDetect = ask(c, "workout detection", Cmd.SPORT_DETECT, Extras.GET, Cmd.SPORT_DETECT_RET, Extras::flagReply) ?: old.sportDetect,
            voiceButton = ask(c, "voice button", Cmd.VOICE_BUTTON, Extras.GET, Cmd.VOICE_BUTTON_RET, Extras::flagReply) ?: old.voiceButton,
            sleepTarget = ask(c, "sleep target", Cmd.SLEEP_TARGET, Extras.GET, Cmd.SLEEP_TARGET_RET, Extras::sleepTargetReply) ?: old.sleepTarget,
            sports = ask(c, "workout list", Cmd.SPORTS_GET, ByteArray(0), Cmd.SPORTS_SET, Extras::sportsReply) ?: old.sports,
            cities = ask(c, "world clock", Cmd.WORLD_CLOCK, Extras.GET, Cmd.WORLD_CLOCK_RET, Extras::worldClockReply) ?: old.cities,
            replies = ask(c, "quick replies", Cmd.QUICK_REPLIES, Extras.GET, Cmd.QUICK_REPLIES_RET, Extras::quickRepliesReply) ?: old.replies,
            todos = ask(c, "to-do list", Cmd.TODO, Extras.GET, Cmd.TODO_RET, Extras::todosReply) ?: old.todos,
            cards = ask(c, "cards", Cmd.CARDS, Extras.GET, Cmd.CARDS_RET, Extras::cardsReply) ?: old.cards,
            women = ask(c, "women's health", Cmd.WOMEN_HEALTH, Extras.GET, Cmd.WOMEN_HEALTH_RET, Extras::womenHealthReply) ?: old.women,
        )
        save(ctx, s)
        s
    }

    private suspend fun set(c: WatchConnection, label: String, cmd: Cmd, payload: ByteArray, ack: Cmd): Boolean {
        val m = c.request(cmd, payload, ack)
        val ok = ack == Cmd.DO_NOT_DISTURB_ACK || ack == Cmd.SPORTS_ACK || Extras.accepted(m.payload)
        AppLog.add("set $label: ${if (ok) "accepted" else "refused (${hex(m.payload)})"}")
        if (!ok) error("the watch refused the $label change")
        return ok
    }

    private fun update(ctx: Context, f: Snapshot.() -> Snapshot) = save(ctx, _state.value.f())

    suspend fun setDnd(ctx: Context, on: Boolean) = WatchLink.use { c ->
        set(c, "do not disturb", Cmd.DO_NOT_DISTURB, Extras.dnd(on), Cmd.DO_NOT_DISTURB_ACK)
        update(ctx) { copy(dnd = on) }
    }

    suspend fun setVitality(ctx: Context, on: Boolean) = WatchLink.use { c ->
        set(c, "vitality", Cmd.VITALITY, Extras.setFlag(on), Cmd.VITALITY_RET)
        update(ctx) { copy(vitality = on) }
    }

    suspend fun setSportDetect(ctx: Context, on: Boolean) = WatchLink.use { c ->
        set(c, "workout detection", Cmd.SPORT_DETECT, Extras.setFlag(on), Cmd.SPORT_DETECT_RET)
        update(ctx) { copy(sportDetect = on) }
    }

    /** Just the voice button's state (the device page reads it on its own). */
    suspend fun readVoiceButton(ctx: Context) = WatchLink.use { c ->
        val v = ask(c, "voice button", Cmd.VOICE_BUTTON, Extras.GET, Cmd.VOICE_BUTTON_RET, Extras::flagReply)
        if (v != null) update(ctx) { copy(voiceButton = v) }
    }

    /** The watch's voice button; when on, pressing it opens Claude voice on the phone (see ClaudeVoice). */
    suspend fun setVoiceButton(ctx: Context, on: Boolean) = WatchLink.use { c ->
        set(c, "voice button", Cmd.VOICE_BUTTON, Extras.setFlag(on), Cmd.VOICE_BUTTON_RET)
        update(ctx) { copy(voiceButton = on) }
    }

    suspend fun setSleepTarget(ctx: Context, minutes: Int) = WatchLink.use { c ->
        set(c, "sleep target", Cmd.SLEEP_TARGET, Extras.sleepTarget(minutes), Cmd.SLEEP_TARGET_RET)
        update(ctx) { copy(sleepTarget = minutes.coerceIn(Extras.SLEEP_MIN, Extras.SLEEP_MAX)) }
    }

    suspend fun setSports(ctx: Context, codes: List<Int>) = WatchLink.use { c ->
        require(codes.isNotEmpty()) { "keep at least one workout" }
        set(c, "workout list", Cmd.SPORTS_SET, Extras.sports(codes), Cmd.SPORTS_ACK)
        // Read back: the watch's own list is the truth.
        val back = ask(c, "workout list", Cmd.SPORTS_GET, ByteArray(0), Cmd.SPORTS_SET, Extras::sportsReply)
        update(ctx) { copy(sports = back ?: codes.take(Extras.MAX_SPORTS)) }
    }

    suspend fun setCities(ctx: Context, ids: List<Int>) = WatchLink.use { c ->
        set(c, "world clock", Cmd.WORLD_CLOCK, Extras.worldClockSet(ids), Cmd.WORLD_CLOCK_RET)
        val back = ask(c, "world clock", Cmd.WORLD_CLOCK, Extras.GET, Cmd.WORLD_CLOCK_RET, Extras::worldClockReply)
        update(ctx) { copy(cities = back ?: ids) }
    }

    suspend fun setReplies(ctx: Context, replies: List<String>) = WatchLink.use { c ->
        val ok = c.sendPaged(Cmd.QUICK_REPLIES, Cmd.QUICK_REPLIES_RET, Extras.quickRepliesData(replies))
        AppLog.add("set quick replies: ${if (ok) "accepted" else "refused"}")
        if (!ok) error("the watch refused the quick replies")
        val back = ask(c, "quick replies", Cmd.QUICK_REPLIES, Extras.GET, Cmd.QUICK_REPLIES_RET, Extras::quickRepliesReply)
        update(ctx) { copy(replies = back ?: replies) }
    }

    suspend fun setTodos(ctx: Context, todos: List<Extras.Todo>) = WatchLink.use { c ->
        val ok = c.sendPaged(Cmd.TODO, Cmd.TODO_RET, Extras.todosData(todos))
        AppLog.add("set to-do list (${todos.size}): ${if (ok) "accepted" else "refused"}")
        if (!ok) error("the watch refused the to-do list")
        val back = ask(c, "to-do list", Cmd.TODO, Extras.GET, Cmd.TODO_RET, Extras::todosReply)
        update(ctx) { copy(todos = back ?: todos) }
    }

    /** Only a reordering (or the cycle switch) of the cards the watch reported is ever sent. */
    suspend fun setCards(ctx: Context, cards: Extras.Cards) = WatchLink.use { c ->
        val current = _state.value.cards ?: error("read the cards from the watch first")
        require(cards.cards.sortedBy { it.hashCode() } == current.cards.sortedBy { it.hashCode() }) { "cards can only be reordered" }
        set(c, "cards", Cmd.CARDS, Extras.cardsSet(cards), Cmd.CARDS_RET)
        val back = ask(c, "cards", Cmd.CARDS, Extras.GET, Cmd.CARDS_RET, Extras::cardsReply)
        update(ctx) { copy(cards = back ?: cards) }
    }

    /**
     * Reorder the watch's faces and choose the one shown. Only a permutation of the watch's own
     * list is sent. The watch acks with a055 [00]; we then ask for the list again ([00] = get).
     */
    suspend fun setFaceOrder(ctx: Context, ids: List<Long>, showIndex: Int) = WatchLink.use { c ->
        val current = WatchSettings(ctx).watchFaceIds
        require(ids.sorted() == current.sorted()) { "faces can only be reordered" }
        val ack = c.request(Cmd.FACE_LIST_SET, Extras.faceListSet(showIndex, ids), Cmd.FACE_LIST)
        AppLog.add("face order sent; watch answered ${hex(ack.payload)}")
        val list = c.request(Cmd.FACE_LIST_SET, Extras.GET, Cmd.FACE_LIST)
        WatchLink.storeFaceList(list.payload)
    }

    /** Tell the watch the phone camera is open (its camera page then shows the shutter). */
    suspend fun cameraOpened() = WatchLink.use { c ->
        val m = c.request(Cmd.CAMERA, Extras.CAMERA_OPENED, Cmd.CAMERA_RET)
        AppLog.add("camera remote: watch answered ${hex(m.payload)}")
    }

    // ---------------- storage ----------------

    private fun ints(a: JSONArray?) = a?.let { (0 until it.length()).map { i -> it.getInt(i) } }
    private fun JSONObject.boolOrNull(k: String) = if (has(k)) getBoolean(k) else null
    private fun JSONObject.intOrNull(k: String) = if (has(k)) getInt(k) else null

    private fun toJson(s: Snapshot): JSONObject = JSONObject().apply {
        put("readAt", s.readAt)
        s.dnd?.let { put("dnd", it) }
        s.vitality?.let { put("vitality", it) }
        s.sportDetect?.let { put("sportDetect", it) }
        s.voiceButton?.let { put("voiceButton", it) }
        s.sleepTarget?.let { put("sleepTarget", it) }
        s.sports?.let { put("sports", JSONArray(it)) }
        s.cities?.let { put("cities", JSONArray(it)) }
        s.replies?.let { put("replies", JSONArray(it)) }
        s.todos?.let { l ->
            put("todos", JSONArray(l.map { t ->
                JSONObject().put("id", t.id).put("text", t.text).put("time", t.time).put("flags", JSONArray(t.flags.map { it.toInt() and 0xFF }))
            }))
        }
        s.cards?.let { cs ->
            put("cardsCycle", cs.cycleScrolling)
            put("cards", JSONArray(cs.cards.map { c ->
                JSONObject().put("type", c.type).put("view", c.viewId)
                    .put("widgets", JSONArray(c.widgets.map { JSONArray(listOf(it.first, it.second)) }))
            }))
        }
        s.women?.let { put("womenBytes", JSONArray(it.bytes)); put("womenDates", JSONArray(it.dates)) }
    }

    private fun fromJson(o: JSONObject) = Snapshot(
        readAt = o.optLong("readAt"),
        dnd = o.boolOrNull("dnd"),
        vitality = o.boolOrNull("vitality"),
        sportDetect = o.boolOrNull("sportDetect"),
        voiceButton = o.boolOrNull("voiceButton"),
        sleepTarget = o.intOrNull("sleepTarget"),
        sports = ints(o.optJSONArray("sports")),
        cities = ints(o.optJSONArray("cities")),
        replies = o.optJSONArray("replies")?.let { a -> (0 until a.length()).map { a.getString(it) } },
        todos = o.optJSONArray("todos")?.let { a ->
            (0 until a.length()).map { i ->
                val t = a.getJSONObject(i)
                Extras.Todo(t.getInt("id"), t.getString("text"), t.getLong("time"),
                    ints(t.optJSONArray("flags"))?.map { it.toByte() }?.toByteArray() ?: ByteArray(4))
            }
        },
        cards = o.optJSONArray("cards")?.let { a ->
            Extras.Cards(o.optBoolean("cardsCycle"), (0 until a.length()).map { i ->
                val c = a.getJSONObject(i)
                val w = c.optJSONArray("widgets")
                Extras.Card(c.getInt("type"), c.optInt("view"),
                    w?.let { (0 until it.length()).map { j -> it.getJSONArray(j).let { p -> p.getInt(0) to p.getInt(1) } } } ?: emptyList())
            })
        },
        women = o.optJSONArray("womenBytes")?.let { b ->
            Extras.WomenHealth(ints(b)!!, o.optJSONArray("womenDates")?.let { d -> (0 until d.length()).map { d.getLong(it) } } ?: emptyList())
        },
    )
}
