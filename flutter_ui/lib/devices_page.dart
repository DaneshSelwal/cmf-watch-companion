import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/material.dart';

import 'engine.dart';
import 'theme.dart';

/// My devices: the watch, battery, quick actions and the tiles (same order as Nothing X's device page).
class DevicesPage extends StatefulWidget {
  const DevicesPage({super.key});
  @override
  State<DevicesPage> createState() => _DevicesPageState();
}

class _DevicesPageState extends State<DevicesPage> {
  WatchState s = WatchState.empty;
  StreamSubscription<WatchState>? sub;
  String? busy;

  @override
  void initState() {
    super.initState();
    Engine.state().then((v) => mounted ? setState(() => s = v) : null);
    sub = Engine.states.listen((v) => mounted ? setState(() => s = v) : null);
  }

  @override
  void dispose() {
    sub?.cancel();
    super.dispose();
  }

  Future<void> act(String label, Future<void> Function() f) async {
    setState(() => busy = label);
    try {
      await f();
    } catch (e) {
      if (mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('$label: $e')));
    }
    final v = await Engine.state();
    if (mounted) setState(() { s = v; busy = null; });
  }

  @override
  Widget build(BuildContext context) {
    return RefreshIndicator(
      color: Ex.accent,
      onRefresh: () => act('Sync', Engine.syncNow),
      child: ListView(padding: const EdgeInsets.fromLTRB(16, 8, 16, 32), children: [
        if (s.lastLog != null)
          Padding(
            padding: const EdgeInsets.only(left: 4, bottom: 8),
            child: Text(s.lastLog!.replaceFirst(RegExp(r'^\S+ \S+\s+'), ''),
                maxLines: 1, overflow: TextOverflow.ellipsis, style: const TextStyle(color: Ex.dim, fontSize: 12)),
          ),
        const SizedBox(height: 8),
        Center(child: _WatchRing(battery: s.battery, connected: s.connected, charging: s.charging)),
        const SizedBox(height: 16),
        Center(child: Text(s.name, style: const TextStyle(fontSize: 22, color: Ex.text))),
        const SizedBox(height: 6),
        Center(
          child: Row(mainAxisSize: MainAxisSize.min, children: [
            Container(width: 8, height: 8, decoration: BoxDecoration(shape: BoxShape.circle, color: s.connected ? Ex.good : Ex.dim)),
            const SizedBox(width: 6),
            Text(
              s.connected ? 'Connected${s.battery != null ? ' · ${s.battery}%' : ''}' : (s.paired ? 'Not connected' : 'No watch paired'),
              style: const TextStyle(color: Ex.dim),
            ),
          ]),
        ),
        const SizedBox(height: 18),
        Wrap(alignment: WrapAlignment.center, spacing: 10, runSpacing: 10, children: [
          Pill('Find watch', () => act('Find watch', Engine.findWatch), busy: busy == 'Find watch'),
          Pill('Sync now', () => act('Sync', Engine.syncNow), busy: busy == 'Sync'),
          Pill('Watch report', () => Engine.openNative('HOME')),
        ]),
        const SizedBox(height: 20),
        ExCard(
          onTap: () => Engine.openNative('FACES'),
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            const CardTitle('Dial gallery', trailing: Icon(Icons.more_horiz, color: Ex.dim)),
            const SizedBox(height: 14),
            Row(mainAxisAlignment: MainAxisAlignment.spaceBetween, children: List.generate(4, (i) => const _MiniDial())),
          ]),
        ),
        const SizedBox(height: 12),
        _Grid(tiles: [
          _Tile('Common sports', 'Workouts on the watch', Icons.directions_run, () => Engine.openNative('WORKOUTS')),
          _Tile('Claude voice', 'Watch mic → Claude', Icons.graphic_eq, Engine.claudeVoice, accent: true),
          _Tile('Health monitoring', 'Heart rate, SpO₂, stress', Icons.favorite_border, () => Engine.openNative('HEALTH')),
          _Tile('Notifications', 'Apps that reach the watch', Icons.notifications_none, () => Engine.openNative('NOTIFICATIONS')),
          _Tile('Widgets', 'Cards beside the face', Icons.view_agenda_outlined, () => Engine.openNative('CARDS')),
          _Tile('Reminder', 'Stand and water', Icons.alarm, () => Engine.openNative('REMINDERS')),
          _Tile('Device Settings', 'Contacts, quick reply, DND…', Icons.tune, () => Engine.openNative('DEVICE_SETTINGS')),
          _Tile('About', s.firmware != null ? 'Firmware ${s.firmware}' : 'Watch details', Icons.info_outline,
              () => Engine.openNative('ADVANCED')),
        ]),
      ]),
    );
  }
}

class _WatchRing extends StatelessWidget {
  final int? battery;
  final bool connected, charging;
  const _WatchRing({this.battery, required this.connected, required this.charging});

  @override
  Widget build(BuildContext context) => SizedBox(
        width: 190,
        height: 190,
        child: CustomPaint(
          painter: _RingPainter((battery ?? 0) / 100.0, connected),
          child: Center(
            child: Column(mainAxisSize: MainAxisSize.min, children: [
              Text(battery != null ? '$battery' : '--',
                  style: const TextStyle(fontFamily: 'monospace', fontSize: 48, color: Ex.text, fontWeight: FontWeight.w300)),
              Text(charging ? 'CHARGING' : 'BATTERY %', style: Ex.mono),
            ]),
          ),
        ),
      );
}

class _RingPainter extends CustomPainter {
  final double v;
  final bool on;
  _RingPainter(this.v, this.on);

  @override
  void paint(Canvas c, Size s) {
    final center = s.center(Offset.zero);
    final r = s.shortestSide / 2 - 6;
    // Dotted track, like a dot-matrix dial.
    final dot = Paint()..color = Ex.cardHi;
    final lit = Paint()..color = on ? Ex.accent : Ex.dim;
    const n = 60;
    for (var i = 0; i < n; i++) {
      final a = -math.pi / 2 + i * 2 * math.pi / n;
      final p = center + Offset(math.cos(a), math.sin(a)) * r;
      c.drawCircle(p, 3.2, i < (v * n).round() ? lit : dot);
    }
  }

  @override
  bool shouldRepaint(_RingPainter o) => o.v != v || o.on != on;
}

class _MiniDial extends StatelessWidget {
  const _MiniDial();
  @override
  Widget build(BuildContext context) => Container(
        width: 64,
        height: 64,
        decoration: BoxDecoration(shape: BoxShape.circle, border: Border.all(color: Ex.cardHi, width: 2)),
        child: Center(child: StreamBuilder(
          stream: Stream.periodic(const Duration(seconds: 30)),
          builder: (_, __) {
            final t = TimeOfDay.now();
            return Text('${t.hour.toString().padLeft(2, '0')}:${t.minute.toString().padLeft(2, '0')}',
                style: const TextStyle(fontFamily: 'monospace', color: Ex.text, fontSize: 13));
          },
        )),
      );
}

class _Tile {
  final String title, sub;
  final IconData icon;
  final VoidCallback onTap;
  final bool accent;
  const _Tile(this.title, this.sub, this.icon, this.onTap, {this.accent = false});
}

class _Grid extends StatelessWidget {
  final List<_Tile> tiles;
  const _Grid({required this.tiles});

  @override
  Widget build(BuildContext context) => GridView.count(
        crossAxisCount: 2,
        shrinkWrap: true,
        physics: const NeverScrollableScrollPhysics(),
        mainAxisSpacing: 12,
        crossAxisSpacing: 12,
        childAspectRatio: 1.35,
        children: [
          for (final t in tiles)
            ExCard(
              onTap: t.onTap,
              child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                Text(t.title, style: const TextStyle(fontSize: 16, color: Ex.text)),
                const SizedBox(height: 4),
                Text(t.sub, maxLines: 2, overflow: TextOverflow.ellipsis, style: const TextStyle(color: Ex.dim, fontSize: 12)),
                const Spacer(),
                Icon(t.icon, color: t.accent ? Ex.accent : Ex.dim, size: 22),
              ]),
            ),
        ],
      );
}
