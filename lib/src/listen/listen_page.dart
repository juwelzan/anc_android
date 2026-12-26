import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../native/engine.dart';
import '../texts.dart';
import '../theme.dart';
import 'sound_field.dart';
import 'sound_page.dart';

/// The first page: what is happening, what it does to the sound, and the controls for it.
class ListenPage extends ConsumerWidget {
  const ListenPage({super.key, required this.status});

  final AppStatus status;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final (title, detail) = describeStatus(status);
    final active = status.phase == EnginePhase.active;
    return SafeArea(
      bottom: false,
      child: Column(
        children: [
          Expanded(
            child: ListView(
              padding: const EdgeInsets.only(top: 20, bottom: 12),
              children: [
                Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 20),
                  child: Semantics(
                    liveRegion: true,
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(title, style: context.text.headlineLarge),
                        const SizedBox(height: 6),
                        Text(detail, style: context.text.bodyMedium),
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: 16),
                SizedBox(
                  height: (MediaQuery.sizeOf(context).height * 0.26).clamp(120, 260),
                  child: SoundField(active: active),
                ),
                const SizedBox(height: 12),
                _Readings(active: active),
                const SizedBox(height: 24),
                _SoundChoice(status: status),
              ],
            ),
          ),
          _Controls(status: status),
        ],
      ),
    );
  }
}

/// Measured values, or dashes while nothing is measured.
class _Readings extends ConsumerWidget {
  const _Readings({required this.active});

  final bool active;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final live = active ? ref.watch(liveProvider).value : null;
    final (label, color) = switch (live) {
      null => ('–', context.sound.muted),
      LiveData(howlMuting: true) => ('Feedback', context.sound.noise),
      LiveData(voiceActive: true) => ('Voice', context.sound.voice),
      _ => (live.environment.label, context.colors.onSurface),
    };
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 20),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          _Reading('Hearing', label, color: color),
          _Reading('Background', live == null ? '–' : '${live.noiseDb.round()} dB'),
          _Reading('Reduced by', live == null ? '–' : '${live.reductionDb.round()} dB'),
          _Reading('Delay', live?.latencyMs == null ? '–' : '${live!.latencyMs!.round()} ms'),
        ],
      ),
    );
  }
}

class _Reading extends StatelessWidget {
  const _Reading(this.name, this.value, {this.color});

  final String name;
  final String value;
  final Color? color;

  @override
  Widget build(BuildContext context) => Expanded(
    child: MergeSemantics(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(name, style: context.text.labelMedium, maxLines: 1, overflow: TextOverflow.ellipsis),
          const SizedBox(height: 2),
          Text(
            value,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: context.text.titleMedium!.copyWith(fontFeatures: figures, color: color),
          ),
        ],
      ),
    ),
  );
}

class _SoundChoice extends ConsumerWidget {
  const _SoundChoice({required this.status});

  final AppStatus status;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final engine = ref.read(engineProvider);
    final sound = status.sound;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        SizedBox(
          height: 48,
          child: ListView(
            scrollDirection: Axis.horizontal,
            padding: const EdgeInsets.symmetric(horizontal: 20),
            children: [
              for (final mode in SoundMode.values)
                Padding(
                  padding: const EdgeInsets.only(right: 8),
                  child: ChoiceChip(
                    label: Text(mode.label),
                    selected: sound.mode == mode,
                    showCheckmark: false,
                    onSelected: (_) => engine.setMode(mode),
                  ),
                ),
            ],
          ),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(20, 4, 20, 0),
          child: Text(sound.mode.description, style: context.text.bodyMedium),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(20, 20, 20, 0),
          child: Row(
            children: [
              Expanded(child: Text('Noise reduction', style: context.text.titleMedium)),
              Text('${(sound.strength * 100).round()} %', style: context.text.titleMedium!.copyWith(fontFeatures: figures)),
            ],
          ),
        ),
        Slider(
          padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
          value: sound.strength,
          divisions: 20,
          semanticFormatterCallback: (value) => '${(value * 100).round()} percent',
          onChanged: (value) => engine.setSound(sound.change(strength: value)),
        ),
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 8),
          child: OverflowBar(
            alignment: MainAxisAlignment.spaceBetween,
            children: [
              TextButton(
                onPressed: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const SoundPage())),
                child: const Text('All sound settings'),
              ),
              if (status.phase == EnginePhase.active)
                TextButton(
                  onPressed: () => engine.setBypass(!status.bypass),
                  child: Text(status.bypass ? 'Reduce noise again' : 'Hear the original'),
                ),
            ],
          ),
        ),
      ],
    );
  }
}

/// The large button. It always offers the one step that makes sense now.
class _Controls extends ConsumerWidget {
  const _Controls({required this.status});

  final AppStatus status;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final engine = ref.read(engineProvider);
    final phase = status.phase;
    final (String label, VoidCallback? action) = switch (phase) {
      EnginePhase.permissionRequired => ('Allow microphone', () => allowMicrophone(engine)),
      EnginePhase.preparing || EnginePhase.starting || EnginePhase.recovering => ('Starting', null),
      EnginePhase.active => ('Pause', engine.pause),
      EnginePhase.paused || EnginePhase.interrupted => ('Resume', engine.start),
      EnginePhase.error => ('Try again', engine.start),
      EnginePhase.deviceDisconnected => ('Waiting for headphones', null),
      EnginePhase.monitoring => ('Connect headphones to start', null),
      _ => status.connected.isEmpty ? ('Connect headphones to start', null) : ('Start', engine.start),
    };
    final quiet = phase == EnginePhase.active;
    return Padding(
      padding: const EdgeInsets.fromLTRB(20, 8, 20, 12),
      child: Row(
        children: [
          Expanded(
            child: SizedBox(
              height: 64,
              child: FilledButton(
                style: FilledButton.styleFrom(
                  backgroundColor: quiet ? context.colors.onSurface : null,
                  foregroundColor: quiet ? context.colors.surface : null,
                  textStyle: context.text.titleMedium!.copyWith(fontSize: 18),
                ),
                onPressed: action,
                child: Text(label, textAlign: TextAlign.center),
              ),
            ),
          ),
          if (phase.inSession) ...[
            const SizedBox(width: 10),
            SizedBox(
              height: 64,
              child: OutlinedButton(onPressed: engine.stop, child: const Text('Stop')),
            ),
          ],
        ],
      ),
    );
  }
}

/// Asks for the microphone. If Android no longer shows its dialog, opens the app's system settings.
Future<void> allowMicrophone(SmartAudioApi engine) async {
  if (!await engine.requestPermission(AppPermission.microphone)) await engine.openSystemPage(SystemPage.appDetails);
}
