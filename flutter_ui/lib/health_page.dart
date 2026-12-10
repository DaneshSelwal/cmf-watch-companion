import 'dart:math' as math;

import 'package:flutter/material.dart';

import 'engine.dart';
import 'theme.dart';

/// Health: today's activity rings, then heart rate, blood oxygen, sleep, stress and recent workouts.
class HealthPage extends StatefulWidget {
  const HealthPage({super.key});
  @override
  State<HealthPage> createState() => _HealthPageState();
}

class _HealthPageState extends State<HealthPage> {
  List<Day> days = const [];
  int goal = 8000;
  bool loading = true;

  @override
  void initState() {
    super.initState();
    load();
  }

  Future<void> load() async {
    try {
      final d = await Engine.health(days: 7);
      final s = await Engine.state();
      if (mounted) setState(() { days = d; goal = s.stepGoal; loading = false; });
    } catch (_) {
      if (mounted) setState(() => loading = false);
    }
  }

  Day? get today => days.isEmpty ? null : days.last;

  @override
  Widget build(BuildContext context) {
    if (loading) return const Center(child: CircularProgressIndicator(color: Ex.accent));
    final t = today;
    final recent = days.reversed.expand((d) => d.workouts).take(3).toList();
    final night = days.reversed.map((d) => d.night).firstWhere((n) => n != null, orElse: () => null);
    return RefreshIndicator(
      color: Ex.accent,
      onRefresh: () async { await Engine.syncNow(); await load(); },
      child: ListView(padding: const EdgeInsets.fromLTRB(16, 8, 16, 32), children: [
        ExCard(
          onTap: () => Engine.openNative('HEALTH_TAB'),
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            const CardTitle("Today's activities"),
            const SizedBox(height: 14),
            Row(children: [
              SizedBox(
                width: 120,
                height: 120,
                child: CustomPaint(painter: _Rings([
                  ((t?.steps ?? 0) / goal, Ex.accent),
                  ((t?.calories ?? 0) / 500.0, Ex.stress),
                  ((t?.distanceKm ?? 0) / 6.0, Ex.oxygen),
                ])),
              ),
              const SizedBox(width: 18),
              Expanded(
                child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                  _Stat('Steps', '${t?.steps ?? 0}', '/ $goal', Ex.accent),
                  _Stat('Calories', '${t?.calories ?? 0}', 'kcal', Ex.stress),
                  _Stat('Distance', (t?.distanceKm ?? 0).toStringAsFixed(2), 'km', Ex.oxygen),
                ]),
              ),
            ]),
          ]),
        ),
        const SizedBox(height: 12),
        _MetricCard(
          title: 'Heart rate',
          color: Ex.heart,
          value: t?.heart?['avg'] != null ? '${(t!.heart!['avg'] as num).round()}' : '--',
          unit: 'bpm avg',
          sub: t?.heart?['resting'] != null ? 'Resting ${t!.heart!['resting']} bpm' : null,
          hourly: Day.hourly(t?.heart),
          page: 'HEALTH_TAB',
        ),
        const SizedBox(height: 12),
        Row(children: [
          Expanded(
            child: _SmallCard('Blood oxygen', t?.spo2?['avg'] != null ? '${(t!.spo2!['avg'] as num).round()}' : '--', '%', Ex.oxygen),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: _SmallCard('Stress', t?.stress?['avg'] != null ? '${(t!.stress!['avg'] as num).round()}' : '--', '', Ex.stress),
          ),
        ]),
        const SizedBox(height: 12),
        ExCard(
          onTap: () => Engine.openNative('HEALTH_TAB'),
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            const CardTitle('Sleep'),
            const SizedBox(height: 10),
            if (night == null)
              const Text('No sleep recorded yet', style: TextStyle(color: Ex.dim))
            else ...[
              Text(_hm((night['hours'] as num?)?.toDouble() ?? 0),
                  style: const TextStyle(fontSize: 30, color: Ex.text, fontWeight: FontWeight.w300)),
              const SizedBox(height: 4),
              Text('${_clock(night['start'])} – ${_clock(night['end'])}', style: const TextStyle(color: Ex.dim)),
              const SizedBox(height: 12),
              _StageBar(Map<String, dynamic>.from((night['stageMinutes'] as Map?) ?? const {})),
            ],
          ]),
        ),
        const SizedBox(height: 12),
        ExCard(
          onTap: () => Engine.openNative('HEALTH_TAB'),
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            const CardTitle('Recent exercise'),
            const SizedBox(height: 8),
            if (recent.isEmpty) const Text('No workouts this week', style: TextStyle(color: Ex.dim)),
            for (final w in recent)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 8),
                child: Row(children: [
                  const Icon(Icons.directions_run, color: Ex.accent),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                      Text('${w['type']}', style: const TextStyle(color: Ex.text)),
                      Text(_clock(w['start'], withDay: true), style: const TextStyle(color: Ex.dim, fontSize: 12)),
                    ]),
                  ),
                  Text(
                    [
                      if (w['distanceKm'] != null) '${w['distanceKm']} km',
                      '${(w['minutes'] as num?)?.round() ?? 0} min',
                      if (w['calories'] != null) '${w['calories']} kcal',
                    ].join(' · '),
                    style: const TextStyle(color: Ex.dim, fontSize: 12),
                  ),
                ]),
              ),
          ]),
        ),
      ]),
    );
  }

  static String _hm(double hours) => '${hours.floor()} h ${((hours - hours.floor()) * 60).round()} min';

  static String _clock(dynamic iso, {bool withDay = false}) {
    final d = DateTime.tryParse('${iso ?? ''}');
    if (d == null) return '--:--';
    final hm = '${d.hour.toString().padLeft(2, '0')}:${d.minute.toString().padLeft(2, '0')}';
    return withDay ? '${d.day.toString().padLeft(2, '0')}/${d.month.toString().padLeft(2, '0')} $hm' : hm;
  }
}

class _Stat extends StatelessWidget {
  final String label, value, unit;
  final Color color;
  const _Stat(this.label, this.value, this.unit, this.color);

  @override
  Widget build(BuildContext context) => Padding(
        padding: const EdgeInsets.symmetric(vertical: 4),
        child: Row(crossAxisAlignment: CrossAxisAlignment.end, children: [
          Container(width: 8, height: 8, margin: const EdgeInsets.only(bottom: 6, right: 8),
              decoration: BoxDecoration(shape: BoxShape.circle, color: color)),
          Text(value, style: const TextStyle(fontSize: 20, color: Ex.text)),
          const SizedBox(width: 4),
          Padding(padding: const EdgeInsets.only(bottom: 2), child: Text('$unit  $label', style: const TextStyle(color: Ex.dim, fontSize: 12))),
        ]),
      );
}

class _Rings extends CustomPainter {
  final List<(double, Color)> rings;
  _Rings(this.rings);

  @override
  void paint(Canvas c, Size s) {
    final center = s.center(Offset.zero);
    for (var i = 0; i < rings.length; i++) {
      final r = s.shortestSide / 2 - 8 - i * 16.0;
      final track = Paint()..color = rings[i].$2.withValues(alpha: 0.18)..style = PaintingStyle.stroke..strokeWidth = 11..strokeCap = StrokeCap.round;
      final arc = Paint()..color = rings[i].$2..style = PaintingStyle.stroke..strokeWidth = 11..strokeCap = StrokeCap.round;
      final rect = Rect.fromCircle(center: center, radius: r);
      c.drawArc(rect, 0, 2 * math.pi, false, track);
      c.drawArc(rect, -math.pi / 2, 2 * math.pi * rings[i].$1.clamp(0.0, 1.0), false, arc);
    }
  }

  @override
  bool shouldRepaint(_Rings o) => true;
}

class _MetricCard extends StatelessWidget {
  final String title, value, unit, page;
  final String? sub;
  final Color color;
  final List<double?> hourly;
  const _MetricCard({required this.title, required this.value, required this.unit, required this.color, required this.hourly, required this.page, this.sub});

  @override
  Widget build(BuildContext context) => ExCard(
        onTap: () => Engine.openNative(page),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          CardTitle(title),
          const SizedBox(height: 8),
          Row(crossAxisAlignment: CrossAxisAlignment.end, children: [
            Text(value, style: const TextStyle(fontSize: 30, color: Ex.text, fontWeight: FontWeight.w300)),
            const SizedBox(width: 6),
            Padding(padding: const EdgeInsets.only(bottom: 5), child: Text(unit, style: const TextStyle(color: Ex.dim))),
            const Spacer(),
            if (sub != null) Padding(padding: const EdgeInsets.only(bottom: 5), child: Text(sub!, style: const TextStyle(color: Ex.dim, fontSize: 12))),
          ]),
          const SizedBox(height: 12),
          SizedBox(height: 70, width: double.infinity, child: CustomPaint(painter: _Bars(hourly, color))),
          const SizedBox(height: 4),
          const Row(children: [Text('00:00', style: Ex.mono), Spacer(), Text('12:00', style: Ex.mono), Spacer(), Text('23:59', style: Ex.mono)]),
        ]),
      );
}

class _Bars extends CustomPainter {
  final List<double?> v;
  final Color color;
  _Bars(this.v, this.color);

  @override
  void paint(Canvas c, Size s) {
    final vals = v.whereType<double>();
    if (vals.isEmpty) return;
    final lo = vals.reduce(math.min) - 5, hi = vals.reduce(math.max) + 5;
    final w = s.width / 24;
    final p = Paint()..color = color..strokeCap = StrokeCap.round..strokeWidth = math.max(3, w * 0.45);
    final empty = Paint()..color = Ex.cardHi;
    for (var i = 0; i < 24; i++) {
      final x = i * w + w / 2;
      final x0 = v[i];
      if (x0 == null) { c.drawCircle(Offset(x, s.height - 2), 1.6, empty); continue; }
      final h = (x0 - lo) / (hi - lo) * (s.height - 6) + 4;
      c.drawLine(Offset(x, s.height - 2), Offset(x, s.height - h), p);
    }
  }

  @override
  bool shouldRepaint(_Bars o) => true;
}

class _SmallCard extends StatelessWidget {
  final String title, value, unit;
  final Color color;
  const _SmallCard(this.title, this.value, this.unit, this.color);

  @override
  Widget build(BuildContext context) => ExCard(
        onTap: () => Engine.openNative('HEALTH_TAB'),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          CardTitle(title),
          const SizedBox(height: 10),
          Row(crossAxisAlignment: CrossAxisAlignment.end, children: [
            Text(value, style: TextStyle(fontSize: 28, color: color, fontWeight: FontWeight.w300)),
            const SizedBox(width: 4),
            Padding(padding: const EdgeInsets.only(bottom: 4), child: Text(unit, style: const TextStyle(color: Ex.dim))),
          ]),
          const Text('today', style: TextStyle(color: Ex.dim, fontSize: 12)),
        ]),
      );
}

class _StageBar extends StatelessWidget {
  final Map<String, dynamic> minutes;
  const _StageBar(this.minutes);

  static const colors = {'deep': Color(0xFF5B48D6), 'light': Color(0xFF8E7CF0), 'rem': Color(0xFF4FA3F7), 'awake': Color(0xFFF2A33A)};

  @override
  Widget build(BuildContext context) {
    // The engine keys stages by the watch's codes: 1 deep, 2 light, 3 REM, anything else awake.
    const names = {'1': 'deep', '2': 'light', '3': 'rem'};
    final byName = <String, num>{};
    for (final e in minutes.entries) {
      final k = names[e.key] ?? (colors.containsKey(e.key.toLowerCase()) ? e.key.toLowerCase() : 'awake');
      byName[k] = (byName[k] ?? 0) + ((e.value as num?) ?? 0);
    }
    final entries = [for (final k in colors.keys) if ((byName[k] ?? 0) > 0) MapEntry<String, dynamic>(k, byName[k])];
    final total = entries.fold<num>(0, (a, e) => a + (e.value as num));
    if (total == 0) return const SizedBox.shrink();
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      ClipRRect(
        borderRadius: BorderRadius.circular(6),
        child: Row(children: [
          for (final e in entries)
            Expanded(flex: (e.value as num).round().clamp(1, 100000), child: Container(height: 10, color: colors[e.key.toLowerCase()] ?? Ex.sleep)),
        ]),
      ),
      const SizedBox(height: 8),
      Wrap(spacing: 14, children: [
        for (final e in entries)
          Text('${e.key == 'rem' ? 'REM' : e.key[0].toUpperCase() + e.key.substring(1)} ${(e.value as num).round()} min', style: const TextStyle(color: Ex.dim, fontSize: 12)),
      ]),
    ]);
  }
}
