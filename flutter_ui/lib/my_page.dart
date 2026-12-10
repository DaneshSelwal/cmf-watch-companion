import 'package:flutter/material.dart';

import 'engine.dart';
import 'theme.dart';

/// My page: your information, Claude, appearance, permissions and the app log.
class MyPage extends StatelessWidget {
  const MyPage({super.key});

  @override
  Widget build(BuildContext context) {
    Widget item(IconData i, String t, String s, VoidCallback f) => ListTile(
          leading: Icon(i, color: Ex.text),
          title: Text(t, style: const TextStyle(color: Ex.text)),
          subtitle: Text(s, style: const TextStyle(color: Ex.dim, fontSize: 12)),
          trailing: const Icon(Icons.chevron_right, color: Ex.dim),
          onTap: f,
        );
    return Scaffold(
      appBar: AppBar(
        backgroundColor: Ex.bg,
        title: const Text('My page', style: TextStyle(fontFamily: 'serif', fontSize: 26)),
      ),
      body: ListView(padding: const EdgeInsets.all(16), children: [
        ExCard(
          padding: const EdgeInsets.symmetric(vertical: 6),
          child: Column(children: [
            item(Icons.accessibility_new, 'Health information', 'Height, weight, age: for calories', () => Engine.openNative('PROFILE')),
            item(Icons.auto_awesome, 'Claude', 'Let Claude read your health data', () => Engine.openNative('CLAUDE')),
            item(Icons.graphic_eq, 'Claude voice', 'Try the watch mic → Claude', Engine.claudeVoice),
          ]),
        ),
        const SizedBox(height: 12),
        ExCard(
          padding: const EdgeInsets.symmetric(vertical: 6),
          child: Column(children: [
            item(Icons.contrast, 'Appearance', 'Light, dark or follow the phone', () => Engine.openNative('APPEARANCE')),
            item(Icons.verified_user_outlined, 'Permissions & setup', 'What the app is allowed to do', () => Engine.openNative('MY_PAGE')),
            item(Icons.receipt_long, 'App log', 'What the app did, newest first',
                () => Navigator.of(context).push(MaterialPageRoute(builder: (_) => const _LogPage()))),
          ]),
        ),
        const SizedBox(height: 24),
        const Center(child: Text('Everything X · wellness tool, not a medical device', style: TextStyle(color: Ex.dim, fontSize: 12))),
      ]),
    );
  }
}

class _LogPage extends StatelessWidget {
  const _LogPage();

  @override
  Widget build(BuildContext context) => Scaffold(
        appBar: AppBar(backgroundColor: Ex.bg, title: const Text('App log')),
        body: FutureBuilder<List<String>>(
          future: Engine.log(),
          builder: (_, snap) => ListView(
            padding: const EdgeInsets.all(12),
            children: [
              for (final l in snap.data ?? const <String>[])
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 2),
                  child: Text(l, style: const TextStyle(fontFamily: 'monospace', fontSize: 11, color: Ex.dim)),
                ),
            ],
          ),
        ),
      );
}
