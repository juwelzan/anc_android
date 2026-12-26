// The contract between the Flutter interface and the Android engine.
//
// Regenerate both sides with: dart run pigeon --input pigeons/smart_audio_api.dart
import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartOut: 'lib/src/native/smart_audio_api.g.dart',
    kotlinOut:
        'android/app/src/main/kotlin/com/softwareanc/software_anc/bridge/SmartAudioApi.g.kt',
    kotlinOptions: KotlinOptions(package: 'com.softwareanc.software_anc.bridge'),
    dartPackageName: 'software_anc',
  ),
)
enum EnginePhase {
  disabled,
  permissionRequired,
  standby,
  monitoring,
  headphoneDetected,
  bluetoothDetected,
  preparing,
  starting,
  active,
  paused,
  deviceDisconnected,
  interrupted,
  recovering,
  error,
  osRestricted,
}

enum EngineFailure {
  noHeadphones,
  unsupportedDevice,
  microphoneUnavailable,
  outputUnavailable,
  callLinkFailed,
  streamLost,
  audioFocusDenied,
  blockedByAndroid,
  permissionMissing,
  internal,
}

enum InterruptionCause { audioFocus, microphoneInUse }

enum AutomationSetting { off, manual, smart }

enum DisconnectSetting { stop, pause }

enum SoundMode { natural, balanced, strong, studio, custom }

enum HeadphoneKind { wired, usb, bluetooth }

enum MicrophoneSetting { automatic, phone, headset }

enum MotionSetting { off, reduced, full }

enum NoiseEnvironment { quiet, fan, traffic, wind, hum, conversation, mixed }

enum NativeEventType {
  deviceConnected,
  deviceDisconnected,
  bluetoothConnected,
  wiredConnected,
  engineStarting,
  engineStarted,
  enginePaused,
  engineStopped,
  engineError,
  routeChanged,
  permissionRequired,
  overlayChanged,
  notificationAction,
  serviceRecovered,
  audioFocusChanged,
}

enum AppPermission { microphone, bluetooth, notifications }

enum SystemPage { overlay, appDetails, notifications, battery, autostart }

class SoundSettings {
  SoundSettings({
    required this.mode,
    required this.strength,
    required this.voiceEnhancement,
    required this.highPassHz,
    required this.gateEnabled,
    required this.gateThresholdDb,
    required this.autoLevel,
    required this.outputGainDb,
    required this.adaptive,
  });
  SoundMode mode;
  double strength;
  double voiceEnhancement;
  double highPassHz;
  bool gateEnabled;
  double gateThresholdDb;
  bool autoLevel;
  double outputGainDb;
  bool adaptive;
}

class HeadphonesInfo {
  HeadphonesInfo({
    required this.key,
    required this.kind,
    required this.name,
    required this.hasMicrophone,
    required this.hasMediaOutput,
  });
  String key;
  HeadphoneKind kind;
  String name;
  bool hasMicrophone;
  bool hasMediaOutput;
}

class KindSettings {
  KindSettings({
    required this.kind,
    required this.autoStart,
    required this.microphone,
    this.sound,
  });
  HeadphoneKind kind;
  bool autoStart;
  MicrophoneSetting microphone;
  SoundSettings? sound;
}

/// Null means "as for its kind".
class DeviceSettings {
  DeviceSettings({
    required this.key,
    required this.kind,
    required this.name,
    required this.lastUsed,
    this.autoStart,
    this.microphone,
    this.sound,
  });
  String key;
  HeadphoneKind kind;
  String name;
  int lastUsed;
  bool? autoStart;
  MicrophoneSetting? microphone;
  SoundSettings? sound;
}

class CapsuleOptions {
  CapsuleOptions({
    required this.enabled,
    required this.showOnConnect,
    required this.autoHideSeconds,
    required this.startExpanded,
    required this.motion,
    required this.opacity,
  });
  bool enabled;
  bool showOnConnect;
  int autoHideSeconds;
  bool startExpanded;
  MotionSetting motion;
  double opacity;
}

class RouteInfo {
  RouteInfo({
    required this.callLink,
    required this.usesHeadsetMicrophone,
    required this.headsetHasNoMicrophone,
    required this.sampleRate,
  });

  /// Two-way Bluetooth call link with speech quality, instead of media quality.
  bool callLink;
  bool usesHeadsetMicrophone;

  /// The user asked for the headset microphone, but there is none.
  bool headsetHasNoMicrophone;
  int sampleRate;
}

class PermissionStatus {
  PermissionStatus({
    required this.microphone,
    required this.bluetooth,
    required this.notifications,
    required this.overlay,
    required this.batteryUnrestricted,
  });
  bool microphone;
  bool bluetooth;
  bool notifications;
  bool overlay;
  bool batteryUnrestricted;
}

class PhoneInfo {
  PhoneInfo({
    required this.model,
    required this.androidVersion,
    required this.apiLevel,
    required this.hasAutostartSetting,
    required this.lowLatencyAudio,
    required this.outputSampleRate,
    required this.outputBurst,
    required this.callLinkSelection,
    required this.silenceDetection,
  });
  String model;
  String androidVersion;
  int apiLevel;

  /// The maker adds its own switch that decides whether apps may run in the background.
  bool hasAutostartSetting;
  bool lowLatencyAudio;
  int outputSampleRate;
  int outputBurst;

  /// Android 12 and later let an app choose the device for the call link.
  bool callLinkSelection;

  /// Android 10 and later tell an app when its microphone is silenced.
  bool silenceDetection;
}

class AppStatus {
  AppStatus({
    required this.phase,
    required this.connected,
    required this.automation,
    required this.onDisconnect,
    required this.sound,
    required this.kinds,
    required this.devices,
    required this.capsule,
    required this.permissions,
    required this.armed,
    required this.overlayVisible,
    required this.bypass,
    required this.onboardingDone,
    this.failure,
    this.interruption,
    this.device,
    this.route,
  });
  EnginePhase phase;
  EngineFailure? failure;
  InterruptionCause? interruption;

  /// Headphones of the current session.
  HeadphonesInfo? device;
  List<HeadphonesInfo> connected;
  RouteInfo? route;
  AutomationSetting automation;
  DisconnectSetting onDisconnect;

  /// The settings in force for [device], or the main ones.
  SoundSettings sound;
  List<KindSettings> kinds;
  List<DeviceSettings> devices;
  CapsuleOptions capsule;
  PermissionStatus permissions;
  bool armed;
  bool overlayVisible;
  bool bypass;
  bool onboardingDone;
}

/// Measurements of the running session. Levels are in dB relative to full scale.
class LiveData {
  LiveData({
    required this.sequence,
    required this.inputDb,
    required this.inputPeakDb,
    required this.outputDb,
    required this.noiseDb,
    required this.reductionDb,
    required this.voiceProbability,
    required this.voiceActive,
    required this.environment,
    required this.environmentConfidence,
    required this.mainsHz,
    required this.howlMuting,
    required this.howlDetections,
    required this.clippedSamples,
    required this.inputBands,
    required this.noiseBands,
    required this.outputBands,
    required this.inputWave,
    required this.outputWave,
    required this.processingMeanMicros,
    required this.processingP99Micros,
    required this.processingMaxMicros,
    required this.blockMicros,
    required this.sampleRate,
    required this.lowLatencyOutput,
    required this.bufferMs,
    required this.underruns,
    required this.droppedBlocks,
    required this.muted,
    required this.inputName,
    required this.outputName,
    this.latencyMs,
  });
  int sequence;
  double inputDb;
  double inputPeakDb;
  double outputDb;
  double noiseDb;
  double reductionDb;
  double voiceProbability;
  bool voiceActive;
  NoiseEnvironment environment;
  double environmentConfidence;
  double mainsHz;
  bool howlMuting;
  int howlDetections;
  int clippedSamples;
  Float64List inputBands;
  Float64List noiseBands;
  Float64List outputBands;
  Float64List inputWave;
  Float64List outputWave;
  double processingMeanMicros;
  double processingP99Micros;
  double processingMaxMicros;
  double blockMicros;
  int sampleRate;
  bool lowLatencyOutput;
  double? latencyMs;
  double bufferMs;
  int underruns;
  int droppedBlocks;
  bool muted;
  String inputName;
  String outputName;
}

class NativeEvent {
  NativeEvent({required this.type, required this.detail, required this.timeMillis});
  NativeEventType type;
  String detail;
  int timeMillis;
}

@HostApi()
abstract class SmartAudioApi {
  AppStatus getStatus();
  PhoneInfo getPhoneInfo();

  /// The latest events, oldest first.
  List<NativeEvent> getEvents();

  void start();
  void pause();
  void stop();

  void setAutomation(AutomationSetting automation);
  void setDisconnectAction(DisconnectSetting action);

  /// Loads a preset for the current headphones.
  void setMode(SoundMode mode);
  void setSound(SoundSettings sound);
  void setKind(KindSettings kind);
  void setDevice(DeviceSettings device);
  void forgetDevice(String key);
  void setCapsule(CapsuleOptions options);
  void resetCapsulePosition();

  /// Plays the unprocessed sound for comparison.
  void setBypass(bool bypass);
  void finishOnboarding();

  /// Shows Android's permission dialog. Returns whether the permission is granted now.
  @async
  bool requestPermission(AppPermission permission);
  void openSystemPage(SystemPage page);

  /// The current status at once, then every change.
  Stream<AppStatus> watchStatus();

  /// About twenty measurements a second while a session runs and the app is on screen.
  Stream<LiveData> watchLiveData();
  Stream<NativeEvent> watchEvents();
}
