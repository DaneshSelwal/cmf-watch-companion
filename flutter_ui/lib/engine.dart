import 'dart:convert';

import 'package:flutter/services.dart';

/// Talks to the Kotlin watch engine (FlutterHost.kt). Flutter only draws; every watch action
/// (Bluetooth, sync, settings) happens in the engine.
class Engine {
  static const _m = MethodChannel('everythingx/engine');
  static const _events = EventChannel('everythingx/state');

  /// Watch state, pushed whenever the connection changes or an action finishes.
  static Stream<WatchState> get states =>
      _events.receiveBroadcastStream().map((e) => WatchState.from(Map<String, dynamic>.from(e as Map)));

  static Future<WatchState> state() async =>
      WatchState.from(Map<String, dynamic>.from(await _m.invokeMethod('state') as Map));

  /// Daily health summaries, oldest first (same data the Claude connector gets).
  static Future<List<Day>> health({int days = 7}) async {
    final raw = await _m.invokeMethod<String>('health', {'days': days}) ?? '{}';
    final list = (jsonDecode(raw)['days'] as List? ?? const []);
    final out = list.map((d) => Day(Map<String, dynamic>.from(d as Map))).toList();
    out.sort((a, b) => a.date.compareTo(b.date));
    return out;
  }

  static Future<void> syncNow() => _m.invokeMethod('syncNow');
  static Future<void> findWatch() => _m.invokeMethod('findWatch');
  static Future<void> claudeVoice() => _m.invokeMethod('claudeVoice');
  static Future<void> setStepGoal(int goal) => _m.invokeMethod('setStepGoal', {'goal': goal});

  /// Open a screen that's still drawn by the Kotlin side (name of its Page, or HEALTH_TAB).
  static Future<void> openNative(String page) => _m.invokeMethod('openNative', {'page': page});

  static Future<List<String>> log() async => List<String>.from(await _m.invokeMethod('log') as List);
}

class WatchState {
  final bool paired, connected, charging;
  final String name;
  final int? battery, seenAt;
  final String? firmware, lastLog;
  final int stepGoal;

  WatchState.from(Map<String, dynamic> m)
      : paired = m['paired'] == true,
        connected = m['connected'] == true,
        charging = m['charging'] == true,
        name = (m['name'] as String?) ?? 'CMF Watch Pro 2',
        battery = m['battery'] as int?,
        seenAt = m['seenAt'] as int?,
        firmware = m['firmware'] as String?,
        lastLog = m['lastLog'] as String?,
        stepGoal = (m['stepGoal'] as int?) ?? 8000;

  static final empty = WatchState.from(const {});
}

/// One day from the engine's summary.
class Day {
  final Map<String, dynamic> j;
  Day(this.j);

  String get date => j['date'] as String? ?? '';
  int get steps => (j['steps'] as num?)?.toInt() ?? 0;
  int get calories => (j['calories'] as num?)?.toInt() ?? 0;
  double get distanceKm => ((j['distance'] as num?) ?? 0) / 1000.0;

  Map<String, dynamic>? _o(String k) => j[k] is Map ? Map<String, dynamic>.from(j[k] as Map) : null;

  Map<String, dynamic>? get heart => _o('heart');
  Map<String, dynamic>? get spo2 => _o('spo2');
  Map<String, dynamic>? get stress => _o('stress');

  /// The longest sleep of the day (the night), if any.
  Map<String, dynamic>? get night {
    final s = (j['sleep'] as List?)?.map((e) => Map<String, dynamic>.from(e as Map)).toList() ?? const [];
    if (s.isEmpty) return null;
    s.sort((a, b) => ((b['hours'] as num?) ?? 0).compareTo((a['hours'] as num?) ?? 0));
    return s.first;
  }

  List<Map<String, dynamic>> get workouts =>
      (j['workoutList'] as List?)?.map((e) => Map<String, dynamic>.from(e as Map)).toList() ?? const [];

  /// 24 hourly averages (null where nothing was measured). The engine sends [hour, avg] pairs.
  static List<double?> hourly(Map<String, dynamic>? o) {
    final out = List<double?>.filled(24, null);
    final h = o?['hourly'];
    if (h is List) {
      for (final p in h) {
        if (p is List && p.length >= 2 && p[0] is num && p[1] is num) {
          final hour = (p[0] as num).toInt();
          if (hour >= 0 && hour < 24) out[hour] = (p[1] as num).toDouble();
        }
      }
    }
    return out;
  }
}
