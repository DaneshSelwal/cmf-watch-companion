package io.github.daneshselwal.cmfcompanion.protocol

// Started from src/cmfwatch/commands.py (Gadgetbridge CmfCommand.java); the entries under "Decoded from
// firmware 1.0.0.73" were added from our own firmware reading (docs/WATCH_CAPABILITIES.md).
enum class Cmd(val cmd1: Int, val cmd2: Int) {
    ACTIVITY_DATA(0x0056, 0x0001),
    ACTIVITY_FETCH_1(0xffff, 0x8005),
    ACTIVITY_FETCH_2(0xffff, 0x9057),
    ACTIVITY_FETCH_ACK_1(0xffff, 0x0005),
    ACTIVITY_FETCH_ACK_2(0xffff, 0xa057),
    ALARMS_GET(0x0063, 0x0002),
    ALARMS_SET(0x0063, 0x0001),
    APP_NOTIFICATION(0x0065, 0x0001),
    AUTH_NONCE_REPLY(0xffff, 0x004c),
    AUTH_NONCE_REQUEST(0xffff, 0x804b),
    AUTH_PAIR_REPLY(0xffff, 0x0048),
    AUTH_PAIR_REQUEST(0xffff, 0x8047),
    AUTH_PHONE_NAME(0xffff, 0x8049),
    AUTH_WATCH_MAC(0xffff, 0x0049),
    AUTH_FAILED(0xffff, 0xa061),
    AUTHENTICATED_CONFIRM_REPLY(0xffff, 0x0004),
    AUTHENTICATED_CONFIRM_REQUEST(0xffff, 0x804d),
    BATTERY(0x005c, 0x0001),
    CALL_REMINDER_REQUEST(0xffff, 0x9066),
    CALL_REMINDER_RESPONSE(0xffff, 0xa066),
    CONTACTS_GET(0x00d5, 0x0002),
    CONTACTS_SET(0x00d5, 0x0001),
    DATA_CHUNK_REQUEST_AGPS(0xffff, 0xa05f),
    DATA_CHUNK_REQUEST_FIRMWARE(0xffff, 0xa042),
    DATA_CHUNK_REQUEST_WATCHFACE(0xffff, 0xa064),
    DATA_CHUNK_WRITE_AGPS(0xffff, 0x905f),
    DATA_CHUNK_WRITE_FIRMWARE(0xffff, 0x9042),
    DATA_CHUNK_WRITE_WATCHFACE(0xffff, 0x9064),
    DATA_TRANSFER_AGPS_FINISH_ACK_1(0xffff, 0xa060),
    DATA_TRANSFER_AGPS_FINISH_ACK_2(0xffff, 0x9060),
    DATA_TRANSFER_AGPS_INIT_REPLY(0xffff, 0xa05e),
    DATA_TRANSFER_AGPS_INIT_REQUEST(0xffff, 0x905e),
    DATA_TRANSFER_FIRMWARE_INIT_1_REQUEST(0xffff, 0x9052),
    DATA_TRANSFER_FIRMWARE_INIT_1_REPLY(0xffff, 0xa052),
    DATA_TRANSFER_FIRMWARE_INIT_2_REQUEST(0xffff, 0x9040),
    DATA_TRANSFER_FIRMWARE_INIT_2_REPLY(0xffff, 0xa040),
    DATA_TRANSFER_FIRMWARE_FINISH_ACK_1(0xffff, 0xa041),
    DATA_TRANSFER_FIRMWARE_FINISH_ACK_2(0xffff, 0x9041),
    DATA_TRANSFER_WATCHFACE_FINISH_ACK_1(0xffff, 0xa065),
    DATA_TRANSFER_WATCHFACE_FINISH_ACK_2(0xffff, 0x9065),
    DATA_TRANSFER_WATCHFACE_INIT_1_REQUEST(0xffff, 0x8052),
    DATA_TRANSFER_WATCHFACE_INIT_1_REPLY(0xffff, 0x0052),
    DATA_TRANSFER_WATCHFACE_INIT_2_REPLY(0xffff, 0xa063),
    DATA_TRANSFER_WATCHFACE_INIT_2_REQUEST(0xffff, 0x9063),
    /** Watch Pro 2 form (cmf-watch-utils, verified on hardware): [03, old id LE, new id LE, size LE]. */
    WATCHFACE_INSTALL_REQUEST(0xffff, 0x9075),
    WATCHFACE_INSTALL_REPLY(0xffff, 0xa075),
    DO_NOT_DISTURB(0x0099, 0x0001),
    FACTORY_RESET(0x009a, 0x0001),
    FIND_PHONE(0x005b, 0x0001),
    FIND_WATCH(0x005d, 0x0001),
    FIRMWARE_VERSION_GET(0xffff, 0x8006),
    FIRMWARE_VERSION_RET(0xffff, 0x0006),
    GOALS_SET(0x005e, 0x0001),
    GPS_COORDS(0xffff, 0x906a),
    /** The watch asks for the phone's position (e.g. when a workout starts); answer with GPS_COORDS. */
    LOCATION_REQUEST(0xffff, 0xa06a),
    HEART_MONITORING_ALERTS(0xffff, 0x9059),
    HEART_MONITORING_ENABLED_GET(0x009b, 0x0002),
    HEART_MONITORING_ENABLED_SET(0x009b, 0x0001),
    HEART_RATE_RESTING(0x00da, 0x0001),
    HEART_RATE_MANUAL_AUTO(0x0053, 0x0001),
    HEART_RATE_WORKOUT(0x00e0, 0x0001),
    LANGUAGE_RET(0xffff, 0xa06b),
    LANGUAGE_SET(0xffff, 0x9058),
    MUSIC_BUTTON(0xffff, 0xa05d),
    MUSIC_INFO_ACK(0xffff, 0xa05c),
    MUSIC_INFO_SET(0xffff, 0x905c),
    SERIAL_NUMBER_GET(0x00de, 0x0002),
    SERIAL_NUMBER_RET(0x00de, 0x0001),
    SLEEP_DATA(0x0058, 0x0001),
    SPO2(0x0055, 0x0001),
    SPORTS_SET(0x00dc, 0x0001),
    STANDING_REMINDER_GET(0x0060, 0x0002),
    STANDING_REMINDER_SET(0x0060, 0x0001),
    STRESS(0x009d, 0x0001),
    TIME_FORMAT(0x005f, 0x0001),
    TIME(0xffff, 0x8004),
    TRIGGER_SYNC(0x005c, 0x0002),
    UNIT_LENGTH(0xffff, 0x9067),
    UNIT_TEMPERATURE(0xffff, 0x9068),
    WAKE_ON_WRIST_RAISE(0x0062, 0x0001),
    /** Height cm, weight kg, age, male flag (firmware 1.0.0.73 handler at 0x100d225c). */
    USER_PROFILE(0x0095, 0x0001),
    WATCHFACE(0x009f, 0x0001),
    WATER_REMINDER_GET(0x0061, 0x0002),
    WATER_REMINDER_SET(0x0061, 0x0001),
    WEATHER_SET_1(0xffff, 0x906b),
    WEATHER_SET_2(0x0066, 0x0001),
    WORKOUT_GPS(0xffff, 0xa05a),
    WORKOUT_SUMMARY(0x0057, 0x0001),
    WORKOUT_SUMMARY_V3(0x0160, 0x0001),

    // ---- Decoded from firmware 1.0.0.73 (app_073.bin handlers), see docs/WATCH_CAPABILITIES.md ----
    /** Get: no payload. The watch answers with DO_NOT_DISTURB [0|1]. Set ack is DO_NOT_DISTURB_ACK. */
    DO_NOT_DISTURB_GET(0x0099, 0x0002),
    DO_NOT_DISTURB_ACK(0x0099, 0x0003),
    /** Get: no payload. The watch answers with SPORTS_SET [count, codes…]. */
    SPORTS_GET(0x00dc, 0x0002),
    SPORTS_ACK(0x00dc, 0x0003),
    /** [01, current index, count, 00, ids u32 LE…] reorders / selects faces; [00] asks for the list. */
    FACE_LIST_SET(0xffff, 0x9055),
    FACE_LIST(0xffff, 0xa055),
    CAMERA(0xffff, 0x9069),
    CAMERA_RET(0xffff, 0xa069),
    CARDS(0xffff, 0x906d),
    CARDS_RET(0xffff, 0xa06d),
    /** Phone → watch after a quick reply was sent: [00] = sent, [01] = failed. */
    QUICK_REPLY_RESULT(0xffff, 0x906e),
    /** Watch → phone: the user picked a quick reply on a notification. */
    QUICK_REPLY_EVENT(0xffff, 0xa06e),
    WORLD_CLOCK(0xffff, 0x906f),
    WORLD_CLOCK_RET(0xffff, 0xa06f),
    VITALITY(0xffff, 0x9070),
    VITALITY_RET(0xffff, 0xa070),
    WOMEN_HEALTH(0xffff, 0x9071),
    WOMEN_HEALTH_RET(0xffff, 0xa071),
    TODO(0xffff, 0x9072),
    TODO_RET(0xffff, 0xa072),
    QUICK_REPLIES(0xffff, 0x9073),
    QUICK_REPLIES_RET(0xffff, 0xa073),
    SLEEP_TARGET(0xffff, 0x9074),
    SLEEP_TARGET_RET(0xffff, 0xa074),
    SPORT_DETECT(0xffff, 0x907a),
    SPORT_DETECT_RET(0xffff, 0xa07a),
    /** The watch's voice button (Nothing calls it "ChatGPT voice"): [00] read, [01 x] set; firmware 908a handler. */
    VOICE_BUTTON(0xffff, 0x908a),
    VOICE_BUTTON_RET(0xffff, 0xa08a);

    companion object {
        private val byCodes = entries.associateBy { (it.cmd1 shl 16) or it.cmd2 }
        fun fromCodes(cmd1: Int, cmd2: Int): Cmd? = byCodes[(cmd1 shl 16) or cmd2]

        /**
         * Lists the watch sends and takes in 200-byte pages, each page starting with the op byte
         * (00 get / 01 set) that is not part of the data (to-do, quick replies).
         */
        val PAGED: Set<Cmd> = setOf(TODO, TODO_RET, QUICK_REPLIES, QUICK_REPLIES_RET)

        /** Sent unencrypted. Everything else is AES-CBC. */
        val PLAINTEXT: Set<Cmd> = setOf(AUTH_PAIR_REPLY, AUTH_PAIR_REQUEST, DATA_CHUNK_WRITE_AGPS, DATA_CHUNK_WRITE_FIRMWARE, DATA_CHUNK_WRITE_WATCHFACE)

        /**
         * Never sent: factory reset and firmware / AGPS transfers. Watch-face upload was unblocked on the
         * boss's request (2026-12-09); it has its own confirm step in the app.
         */
        val BLOCKED: Set<Cmd> = setOf(
            DATA_CHUNK_WRITE_AGPS,
            DATA_CHUNK_WRITE_FIRMWARE,
            DATA_TRANSFER_AGPS_FINISH_ACK_2,
            DATA_TRANSFER_AGPS_INIT_REQUEST,
            DATA_TRANSFER_FIRMWARE_FINISH_ACK_2,
            DATA_TRANSFER_FIRMWARE_INIT_1_REQUEST,
            DATA_TRANSFER_FIRMWARE_INIT_2_REQUEST,
            FACTORY_RESET,
        )
    }
}
