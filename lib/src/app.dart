import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import 'automation/automation_page.dart';
import 'diagnostics/diagnostics_page.dart';
import 'headphones/headphones_page.dart';
import 'listen/listen_page.dart';
import 'native/engine.dart';
import 'onboarding/onboarding_page.dart';
import 'theme.dart';

class SoftwareAncApp extends StatelessWidget {
  const SoftwareAncApp({super.key});

  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'Software ANC',
    debugShowCheckedModeBanner: false,
    theme: buildTheme(Brightness.light),
    darkTheme: buildTheme(Brightness.dark),
    home: const _Home(),
  );
}

class _Home extends ConsumerWidget {
  const _Home();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final status = ref.watch(statusProvider);
    return switch (status) {
      AsyncValue(:final value?) => value.onboardingDone ? _Pages(status: value) : OnboardingPage(status: value),
      AsyncValue(:final error?) => Scaffold(
        body: Center(
          child: Padding(
            padding: const EdgeInsets.all(32),
            child: Text('The audio engine does not answer.\n$error', textAlign: TextAlign.center),
          ),
        ),
      ),
      _ => const Scaffold(),
    };
  }
}

class _Pages extends StatefulWidget {
  const _Pages({required this.status});

  final AppStatus status;

  @override
  State<_Pages> createState() => _PagesState();
}

class _PagesState extends State<_Pages> {
  int _page = 0;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: switch (_page) {
      0 => ListenPage(status: widget.status),
      1 => AutomationPage(status: widget.status),
      2 => HeadphonesPage(status: widget.status),
      _ => DiagnosticsPage(status: widget.status),
    },
    bottomNavigationBar: NavigationBar(
      selectedIndex: _page,
      onDestinationSelected: (page) => setState(() => _page = page),
      destinations: const [
        NavigationDestination(icon: Icon(Icons.graphic_eq), label: 'Listen'),
        NavigationDestination(icon: Icon(Icons.bolt_outlined), selectedIcon: Icon(Icons.bolt), label: 'Automation'),
        NavigationDestination(icon: Icon(Icons.headphones_outlined), selectedIcon: Icon(Icons.headphones), label: 'Headphones'),
        NavigationDestination(icon: Icon(Icons.speed_outlined), selectedIcon: Icon(Icons.speed), label: 'Diagnostics'),
      ],
    ),
  );
}
