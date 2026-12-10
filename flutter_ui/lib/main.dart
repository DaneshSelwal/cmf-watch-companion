import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'devices_page.dart';
import 'health_page.dart';
import 'my_page.dart';
import 'theme.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  SystemChrome.setSystemUIOverlayStyle(const SystemUiOverlayStyle(
    statusBarColor: Colors.transparent,
    statusBarIconBrightness: Brightness.light,
    systemNavigationBarColor: Ex.bg,
  ));
  runApp(const EverythingX());
}

class EverythingX extends StatelessWidget {
  const EverythingX({super.key});

  @override
  Widget build(BuildContext context) => MaterialApp(
        title: 'Everything X',
        debugShowCheckedModeBanner: false,
        theme: Ex.theme,
        home: const Shell(),
      );
}

/// Two text tabs at the top (My devices, Health) and a My page button, like Nothing X's layout.
class Shell extends StatefulWidget {
  const Shell({super.key});
  @override
  State<Shell> createState() => _ShellState();
}

class _ShellState extends State<Shell> {
  int tab = 0;

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      body: SafeArea(
        child: Column(children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 12, 8, 4),
            child: Row(children: [
              _TabLabel('My devices', tab == 0, () => setState(() => tab = 0)),
              const SizedBox(width: 18),
              _TabLabel('Health', tab == 1, () => setState(() => tab = 1)),
              const Spacer(),
              IconButton(
                tooltip: 'My page',
                icon: const Icon(Icons.person_outline, color: Ex.text),
                onPressed: () => Navigator.of(context).push(MaterialPageRoute(builder: (_) => const MyPage())),
              ),
            ]),
          ),
          Expanded(
            child: AnimatedSwitcher(
              duration: const Duration(milliseconds: 220),
              child: tab == 0 ? const DevicesPage(key: ValueKey(0)) : const HealthPage(key: ValueKey(1)),
            ),
          ),
        ]),
      ),
    );
  }
}

class _TabLabel extends StatelessWidget {
  final String text;
  final bool on;
  final VoidCallback tap;
  const _TabLabel(this.text, this.on, this.tap);

  @override
  Widget build(BuildContext context) => GestureDetector(
        onTap: tap,
        child: AnimatedDefaultTextStyle(
          duration: const Duration(milliseconds: 180),
          style: TextStyle(fontFamily: 'serif', fontSize: 26, color: on ? Ex.text : Ex.dim),
          child: Text(text),
        ),
      );
}
