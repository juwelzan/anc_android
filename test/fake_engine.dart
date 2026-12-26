import 'dart:async';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:software_anc/src/native/engine.dart';

HeadphonesInfo wired({String name = 'Wired headphones', bool microphone = true}) =>
    HeadphonesInfo(key: 'wired', kind: HeadphoneKind.wired, name: name, hasMicrophone: microphone, hasMediaOutput: true);

HeadphonesInfo buds() => HeadphonesInfo(
  key: 'bluetooth:1',
  kind: HeadphoneKind.bluetooth,
  name: 'Galaxy Buds2',
  hasMicrophone: true,
  hasMediaOutput: true,
);

SoundSettings balanced() => SoundSettings(
  mode: SoundMode.balanced,
  strength: 0.65,
  voiceEnhancement: 0.25,
  highPassHz: 80,
  gateEnabled: false,
  gateThresholdDb: -60,
  autoLevel: false,
  outputGainDb: 0,
  adaptive: true,
);

AppStatus status({
  EnginePhase phase = EnginePhase.standby,
  EngineFailure? failure,
  InterruptionCause? interruption,
  HeadphonesInfo? device,
  List<HeadphonesInfo>? connected,
  RouteInfo? route,
  AutomationSetting automation = AutomationSetting.smart,
  List<DeviceSettings> devices = const [],
  bool capsule = false,
  bool allGranted = true,
  bool bypass = false,
  bool onboardingDone = true,
}) => AppStatus(
  phase: phase,
  failure: failure,
  interruption: interruption,
  device: device,
  connected: connected ?? [?device],
  route: route,
  automation: automation,
  onDisconnect: DisconnectSetting.stop,
  sound: balanced(),
  kinds: [
    for (final kind in HeadphoneKind.values)
      KindSettings(kind: kind, autoStart: kind != HeadphoneKind.bluetooth, microphone: MicrophoneSetting.automatic),
  ],
  devices: devices,
  capsule: CapsuleOptions(
    enabled: capsule,
    showOnConnect: true,
    autoHideSeconds: 8,
    startExpanded: false,
    motion: MotionSetting.full,
    opacity: 0.95,
  ),
  permissions: PermissionStatus(
    microphone: allGranted,
    bluetooth: allGranted,
    notifications: allGranted,
    overlay: allGranted,
    batteryUnrestricted: false,
  ),
  armed: true,
  overlayVisible: false,
  bypass: bypass,
  onboardingDone: onboardingDone,
);

/// Speech-like loudness with a steady noise floor. For pictures and tests only.
LiveData live(int sequence, {bool howl = false, int underruns = 0}) {
  double voiceAt(double t) {
    final phrase = math.sin(t * 1.1) > -0.45 ? 1.0 : 0.0;
    return phrase * 0.28 * math.pow(math.sin(t * 7.3).abs(), 2) * (0.6 + 0.4 * math.sin(t * 2.1));
  }

  final random = math.Random(sequence);
  final input = Float64List(4);
  final output = Float64List(4);
  for (var i = 0; i < 4; i++) {
    final voice = voiceAt((sequence * 4 + i) / 80);
    input[i] = voice + 0.016 + 0.012 * random.nextDouble();
    output[i] = voice * 0.96 + 0.0022 + 0.0012 * random.nextDouble();
  }
  final speaking = voiceAt(sequence / 20) > 0.01;
  Float64List bands(double Function(int) level) => Float64List.fromList([for (var i = 0; i < 32; i++) level(i)]);
  double speech(int i) => -44 - 0.9 * (i - 9).abs() + 7 * math.sin(i * 1.9);
  return LiveData(
    sequence: sequence,
    inputDb: -31,
    inputPeakDb: -14,
    outputDb: -33,
    noiseDb: -47,
    reductionDb: 14,
    voiceProbability: speaking ? 0.97 : 0.04,
    voiceActive: speaking,
    environment: NoiseEnvironment.fan,
    environmentConfidence: 0.82,
    mainsHz: 0,
    howlMuting: howl,
    howlDetections: howl ? 1 : 0,
    clippedSamples: 0,
    inputBands: bands((i) => math.max(speech(i), -62 - i * 0.4) + 2),
    noiseBands: bands((i) => -62 - i * 0.4),
    outputBands: bands((i) => math.max(speech(i), -80 - i * 0.4)),
    inputWave: input,
    outputWave: output,
    processingMeanMicros: 310,
    processingP99Micros: 520,
    processingMaxMicros: 900,
    blockMicros: 2667,
    sampleRate: 48000,
    lowLatencyOutput: true,
    latencyMs: 61.4,
    bufferMs: 18.2,
    underruns: underruns,
    droppedBlocks: 0,
    muted: false,
    inputName: 'Phone microphone',
    outputName: 'Galaxy Buds2',
  );
}

/// Stands in for the Android side. Records every command.
class FakeEngine implements SmartAudioApi {
  FakeEngine(this._status);

  AppStatus _status;
  final calls = <String>[];
  final _statuses = StreamController<AppStatus>.broadcast();
  final liveData = StreamController<LiveData>.broadcast();
  final events = StreamController<NativeEvent>.broadcast();
  bool grants = true;
  SoundSettings? lastSound;
  KindSettings? lastKind;
  DeviceSettings? lastDevice;
  CapsuleOptions? lastCapsule;

  void emit(AppStatus status) {
    _status = status;
    _statuses.add(status);
  }

  @override
  Stream<AppStatus> watchStatus() async* {
    yield _status;
    yield* _statuses.stream;
  }

  @override
  Stream<LiveData> watchLiveData() => liveData.stream;

  @override
  Stream<NativeEvent> watchEvents() => events.stream;

  @override
  Future<AppStatus> getStatus() async => _status;

  @override
  Future<List<NativeEvent>> getEvents() async => [
    NativeEvent(type: NativeEventType.wiredConnected, detail: 'Wired headphones', timeMillis: 1000),
    NativeEvent(type: NativeEventType.engineStarted, detail: 'Wired headphones', timeMillis: 2000),
  ];

  @override
  Future<PhoneInfo> getPhoneInfo() async => PhoneInfo(
    model: 'Test phone',
    androidVersion: '14',
    apiLevel: 34,
    hasAutostartSetting: true,
    lowLatencyAudio: true,
    outputSampleRate: 48000,
    outputBurst: 256,
    callLinkSelection: true,
    silenceDetection: true,
  );

  @override
  Future<bool> requestPermission(AppPermission permission) async {
    calls.add('request ${permission.name}');
    return grants;
  }

  @override
  Future<void> openSystemPage(SystemPage page) async => calls.add('open ${page.name}');

  @override
  Future<void> setMode(SoundMode mode) async => calls.add('mode ${mode.name}');

  @override
  Future<void> setSound(SoundSettings sound) async {
    lastSound = sound;
    calls.add('sound');
  }

  @override
  Future<void> setKind(KindSettings kind) async {
    lastKind = kind;
    calls.add('kind');
  }

  @override
  Future<void> setDevice(DeviceSettings device) async {
    lastDevice = device;
    calls.add('device');
  }

  @override
  Future<void> setCapsule(CapsuleOptions options) async {
    lastCapsule = options;
    calls.add('capsule');
  }

  @override
  Future<void> setAutomation(AutomationSetting automation) async => calls.add('automation ${automation.name}');

  @override
  Future<void> setBypass(bool bypass) async => calls.add('bypass $bypass');

  @override
  Future<void> forgetDevice(String key) async => calls.add('forget $key');

  @override
  Future<void> start() async => calls.add('start');

  @override
  Future<void> pause() async => calls.add('pause');

  @override
  Future<void> stop() async => calls.add('stop');

  @override
  Future<void> finishOnboarding() async => calls.add('onboarded');

  @override
  Future<void> setDisconnectAction(DisconnectSetting action) async => calls.add('disconnect ${action.name}');

  @override
  Future<void> resetCapsulePosition() async => calls.add('reset capsule');

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}
