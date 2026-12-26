import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../native/engine.dart';
import '../theme.dart';

/// Explains what the app does and asks for each permission by itself, right after saying what it is
/// for. Everything but the first two steps can be skipped.
class OnboardingPage extends ConsumerStatefulWidget {
  const OnboardingPage({super.key, required this.status});

  final AppStatus status;

  @override
  ConsumerState<OnboardingPage> createState() => _OnboardingPageState();
}

class _Step {
  const _Step({required this.title, required this.text, required this.action, this.onAction, this.done = false});

  final String title;
  final String text;
  final String action;

  /// Null if the step only informs.
  final Future<void> Function()? onAction;
  final bool done;
}

class _OnboardingPageState extends ConsumerState<OnboardingPage> {
  int _index = 0;

  List<_Step> _steps() {
    final engine = ref.read(engineProvider);
    final permissions = widget.status.permissions;
    return [
      const _Step(
        title: 'Hear voices with less noise',
        text:
            'The app listens through a microphone, removes background noise and plays the result in your headphones.\n\n'
            'It does not cancel the noise that reaches your ears directly. Only headphones with their own noise '
            'cancelling can do that. Headphones that sit tightly work best.',
        action: 'Continue',
      ),
      _Step(
        title: 'The microphone',
        text:
            'The app needs the microphone while a session runs. Sound is processed on this phone, never stored and never '
            'sent anywhere. The app has no internet access.',
        action: 'Allow microphone',
        onAction: () => engine.requestPermission(AppPermission.microphone),
        done: permissions.microphone,
      ),
      _Step(
        title: 'A notification while it is on',
        text:
            'Whenever the app is ready in the background or uses the microphone, a notification says so. It also has the '
            'buttons to pause and stop.',
        action: 'Allow notifications',
        onAction: () => engine.requestPermission(AppPermission.notifications),
        done: permissions.notifications,
      ),
      _Step(
        title: 'Bluetooth headsets',
        text:
            'With access to nearby devices the app can use the microphone of a Bluetooth headset. Listening over '
            'Bluetooth works without it. Skip this if you use a cable.',
        action: 'Allow nearby devices',
        onAction: () => engine.requestPermission(AppPermission.bluetooth),
        done: permissions.bluetooth,
      ),
      _Step(
        title: 'Start when headphones connect',
        text:
            'Smart mode stays ready behind the notification and starts by itself when you connect wired or USB headphones. '
            'The microphone stays off until then.\n\n'
            'Android sets limits: after a restart of the phone you have to open the app or tap Start once. If you force '
            'the app to stop, it stays off until you open it. Some phones also end background apps to save power.',
        action: 'Turn on Smart mode',
        onAction: () => engine.setAutomation(AutomationSetting.smart),
        done: widget.status.automation != AutomationSetting.off,
      ),
      _Step(
        title: 'A floating control',
        text:
            'A small pill above other apps shows that a session runs and opens its controls. Android asks for this '
            'permission on a separate page. You can hide it at any time.',
        action: 'Allow floating control',
        onAction: () async {
          final capsule = widget.status.capsule;
          await engine.setCapsule(
            CapsuleOptions(
              enabled: true,
              showOnConnect: capsule.showOnConnect,
              autoHideSeconds: capsule.autoHideSeconds,
              startExpanded: capsule.startExpanded,
              motion: capsule.motion,
              opacity: capsule.opacity,
            ),
          );
          if (!widget.status.permissions.overlay) await engine.openSystemPage(SystemPage.overlay);
        },
        done: widget.status.capsule.enabled && permissions.overlay,
      ),
    ];
  }

  void _next(int count) {
    if (_index + 1 < count) {
      setState(() => _index++);
    } else {
      ref.read(engineProvider).finishOnboarding();
    }
  }

  @override
  Widget build(BuildContext context) {
    final steps = _steps();
    final step = steps[_index];
    final asks = step.onAction != null && !step.done;
    return PopScope(
      canPop: _index == 0,
      onPopInvokedWithResult: (popped, _) {
        if (!popped) setState(() => _index--);
      },
      child: Scaffold(
        body: SafeArea(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(24, 16, 24, 16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text('${_index + 1} of ${steps.length}', style: context.text.labelMedium!.copyWith(fontFeatures: figures)),
                Expanded(
                  child: Center(
                    child: SingleChildScrollView(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          SizedBox(height: 120, child: CustomPaint(painter: _QuietingWave(context.sound))),
                          const SizedBox(height: 36),
                          Semantics(header: true, child: Text(step.title, style: context.text.headlineLarge)),
                          const SizedBox(height: 14),
                          Text(step.text, style: context.text.bodyLarge),
                        ],
                      ),
                    ),
                  ),
                ),
                if (step.onAction != null && step.done)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 12),
                    child: Text(
                      'Done',
                      textAlign: TextAlign.center,
                      style: context.text.labelLarge!.copyWith(color: context.sound.voice),
                    ),
                  ),
                SizedBox(
                  height: 60,
                  child: FilledButton(
                    onPressed: asks ? step.onAction : () => _next(steps.length),
                    child: Text(
                      asks
                          ? step.action
                          : _index + 1 == steps.length
                          ? 'Finish'
                          : 'Continue',
                    ),
                  ),
                ),
                SizedBox(
                  height: 48,
                  child: asks ? TextButton(onPressed: () => _next(steps.length), child: const Text('Not now')) : null,
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// A picture of the idea: noise fades away and the voice remains.
class _QuietingWave extends CustomPainter {
  _QuietingWave(this.colors);

  final SoundColors colors;

  static const _voice = [
    0.1,
    0.35,
    0.7,
    0.4,
    0.15,
    0.08,
    0.5,
    0.9,
    0.6,
    0.3,
    0.1,
    0.06,
    0.4,
    0.75,
    0.5,
    0.2,
    0.08,
    0.3,
    0.6,
    0.35,
    0.1,
  ];

  @override
  void paint(Canvas canvas, Size size) {
    final step = size.width / _voice.length;
    final middle = size.height / 2;
    final paint = Paint()
      ..strokeWidth = step * 0.42
      ..strokeCap = StrokeCap.round;
    for (var i = 0; i < _voice.length; i++) {
      final x = (i + 0.5) * step;
      final noise = 0.34 * (1 - i / (_voice.length - 1));
      final reach = middle - paint.strokeWidth / 2;
      final loud = (_voice[i] + noise).clamp(0.0, 1.0) * reach;
      canvas.drawLine(Offset(x, middle - loud), Offset(x, middle + loud), paint..color = colors.noise.withValues(alpha: 0.42));
      final kept = _voice[i] * reach;
      canvas.drawLine(Offset(x, middle - kept), Offset(x, middle + kept), paint..color = colors.voice);
    }
  }

  @override
  bool shouldRepaint(_QuietingWave old) => old.colors != colors;
}
