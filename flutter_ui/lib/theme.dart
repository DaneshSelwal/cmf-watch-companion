import 'package:flutter/material.dart';

/// Everything X's own look: black, soft dark cards, one red accent, dotted "matrix" numbers.
class Ex {
  static const bg = Color(0xFF000000);
  static const card = Color(0xFF161616);
  static const cardHi = Color(0xFF222222);
  static const text = Color(0xFFF2F2F2);
  static const dim = Color(0xFF8A8A8A);
  static const accent = Color(0xFFE5322D);
  static const good = Color(0xFF3CCB6B);
  static const heart = Color(0xFFE5322D);
  static const oxygen = Color(0xFF4FA3F7);
  static const sleep = Color(0xFF8E7CF0);
  static const stress = Color(0xFFF2A33A);

  static final theme = ThemeData(
    brightness: Brightness.dark,
    scaffoldBackgroundColor: bg,
    colorScheme: const ColorScheme.dark(primary: accent, surface: card),
    useMaterial3: true,
    fontFamily: 'sans-serif',
  );

  static const mono = TextStyle(fontFamily: 'monospace', letterSpacing: 1.5, color: dim, fontSize: 11);
}

class ExCard extends StatelessWidget {
  final Widget child;
  final VoidCallback? onTap;
  final EdgeInsets padding;
  const ExCard({super.key, required this.child, this.onTap, this.padding = const EdgeInsets.all(16)});

  @override
  Widget build(BuildContext context) => Material(
        color: Ex.card,
        borderRadius: BorderRadius.circular(22),
        clipBehavior: Clip.antiAlias,
        child: InkWell(onTap: onTap, child: Padding(padding: padding, child: child)),
      );
}

/// Small grey caps title used at the top of cards.
class CardTitle extends StatelessWidget {
  final String text;
  final Widget? trailing;
  const CardTitle(this.text, {super.key, this.trailing});

  @override
  Widget build(BuildContext context) => Row(children: [
        Expanded(child: Text(text.toUpperCase(), style: Ex.mono)),
        if (trailing != null) trailing!,
      ]);
}

class Pill extends StatelessWidget {
  final String text;
  final VoidCallback onTap;
  final bool busy;
  const Pill(this.text, this.onTap, {super.key, this.busy = false});

  @override
  Widget build(BuildContext context) => Material(
        color: Ex.cardHi,
        shape: const StadiumBorder(),
        child: InkWell(
          customBorder: const StadiumBorder(),
          onTap: busy ? null : onTap,
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
            child: busy
                ? const SizedBox(width: 14, height: 14, child: CircularProgressIndicator(strokeWidth: 2, color: Ex.text))
                : Text(text, style: const TextStyle(color: Ex.text, fontSize: 14)),
          ),
        ),
      );
}
