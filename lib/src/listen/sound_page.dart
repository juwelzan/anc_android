import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../native/engine.dart';
import '../texts.dart';
import '../widgets.dart';

/// Every value of the processing chain. Changes apply at once, also while listening.
class SoundPage extends ConsumerWidget {
  const SoundPage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final status = ref.watch(statusProvider).value;
    if (status == null) return const Scaffold();
    final sound = status.sound;
    final set = ref.read(engineProvider).setSound;
    final device = status.device;
    return Scaffold(
      appBar: AppBar(title: Text(sound.mode.label)),
      body: ListView(
        padding: const EdgeInsets.only(top: 12, bottom: 24),
        children: [
          Section(
            title: 'Noise',
            children: [
              SliderRow(
                title: 'Noise reduction',
                detail: 'More makes pauses quieter and voices thinner.',
                value: sound.strength,
                min: 0,
                max: 1,
                divisions: 20,
                format: (value) => '${(value * 100).round()} %',
                onChanged: (value) => set(sound.change(strength: value)),
              ),
              SliderRow(
                title: 'Cut low sounds below',
                detail: 'Removes rumble, for example from traffic.',
                value: sound.highPassHz,
                min: 40,
                max: 300,
                divisions: 26,
                format: (value) => '${value.round()} Hz',
                onChanged: (value) => set(sound.change(highPassHz: value)),
              ),
              SwitchRow(
                title: 'Silence pauses',
                detail: 'Turns the sound down when nobody speaks.',
                value: sound.gateEnabled,
                onChanged: (value) => set(sound.change(gateEnabled: value)),
              ),
              if (sound.gateEnabled)
                SliderRow(
                  title: 'Silence sounds below',
                  value: sound.gateThresholdDb,
                  min: -80,
                  max: -30,
                  divisions: 25,
                  format: (value) => '${value.round()} dB',
                  onChanged: (value) => set(sound.change(gateThresholdDb: value)),
                ),
              SwitchRow(
                title: 'Adapt to surroundings',
                detail: 'Cuts more low sound in traffic and wind, and goes easier among voices.',
                value: sound.adaptive,
                onChanged: (value) => set(sound.change(adaptive: value)),
              ),
            ],
          ),
          Section(
            title: 'Voice',
            children: [
              SliderRow(
                title: 'Voice clarity',
                detail: 'Brighter and denser speech.',
                value: sound.voiceEnhancement,
                min: 0,
                max: 1,
                divisions: 20,
                format: (value) => '${(value * 100).round()} %',
                onChanged: (value) => set(sound.change(voiceEnhancement: value)),
              ),
              SwitchRow(
                title: 'Even loudness',
                detail: 'Raises quiet voices and lowers loud ones.',
                value: sound.autoLevel,
                onChanged: (value) => set(sound.change(autoLevel: value)),
              ),
              SliderRow(
                title: 'Loudness',
                detail: 'A limiter keeps peaks below the maximum.',
                value: sound.outputGainDb,
                min: -20,
                max: 20,
                divisions: 40,
                format: (value) => '${value > 0 ? '+' : ''}${value.round()} dB',
                onChanged: (value) => set(sound.change(outputGainDb: value)),
              ),
            ],
          ),
          if (device != null && status.devices.any((known) => known.key == device.key && known.sound != null))
            Section(title: 'These settings belong to ${device.name}', children: const []),
        ],
      ),
    );
  }
}
