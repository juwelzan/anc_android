import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'smart_audio_api.g.dart';

export 'smart_audio_api.g.dart';

/// The Android engine. It owns all state; the interface only watches it and sends commands.
final engineProvider = Provider<SmartAudioApi>((ref) => SmartAudioApi());

/// The current status at once, then every change. After the app was closed and opened again this is
/// how the interface finds a session that kept running.
final statusProvider = StreamProvider<AppStatus>(
  (ref) => ref.watch(engineProvider).watchStatus(),
);

/// Measurements while a session runs. Costs nothing while no widget watches it.
final liveProvider = StreamProvider.autoDispose<LiveData>(
  (ref) => ref.watch(engineProvider).watchLiveData(),
);

final phoneInfoProvider = FutureProvider<PhoneInfo>(
  (ref) => ref.watch(engineProvider).getPhoneInfo(),
);

/// Everything that happened lately, newest first.
final eventsProvider = StreamProvider.autoDispose<List<NativeEvent>>((ref) async* {
  final engine = ref.watch(engineProvider);
  var events = (await engine.getEvents()).reversed.toList();
  yield events;
  await for (final event in engine.watchEvents()) {
    events = [event, ...events.take(99)];
    yield events;
  }
});

extension PhaseInfo on EnginePhase {
  bool get isRunning =>
      this == EnginePhase.preparing || this == EnginePhase.starting || this == EnginePhase.active;

  bool get inSession =>
      isRunning ||
      this == EnginePhase.paused ||
      this == EnginePhase.interrupted ||
      this == EnginePhase.recovering ||
      this == EnginePhase.deviceDisconnected;
}

extension SoundCopy on SoundSettings {
  /// A changed copy. Any change of a detail turns a preset into a custom sound.
  SoundSettings change({
    double? strength,
    double? voiceEnhancement,
    double? highPassHz,
    bool? gateEnabled,
    double? gateThresholdDb,
    bool? autoLevel,
    double? outputGainDb,
    bool? adaptive,
  }) => SoundSettings(
    mode: SoundMode.custom,
    strength: strength ?? this.strength,
    voiceEnhancement: voiceEnhancement ?? this.voiceEnhancement,
    highPassHz: highPassHz ?? this.highPassHz,
    gateEnabled: gateEnabled ?? this.gateEnabled,
    gateThresholdDb: gateThresholdDb ?? this.gateThresholdDb,
    autoLevel: autoLevel ?? this.autoLevel,
    outputGainDb: outputGainDb ?? this.outputGainDb,
    adaptive: adaptive ?? this.adaptive,
  );
}
