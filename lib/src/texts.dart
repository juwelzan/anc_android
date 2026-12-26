import 'native/engine.dart';

/// The status in words: what is going on, and what it means or what to do about it.
(String, String) describeStatus(AppStatus status) {
  final device = status.device ?? status.connected.lastOrNull;
  final name = device?.name ?? 'Headphones';
  return switch (status.phase) {
    EnginePhase.disabled =>
      device == null
          ? ('Connect headphones', 'The microphone is off.')
          : ('Ready', '$name connected. The microphone is off.'),
    EnginePhase.permissionRequired => (
      'Microphone access needed',
      'The app cannot hear your surroundings without it. Sound is processed on this phone and never stored.',
    ),
    EnginePhase.standby => ('Ready', '$name connected. The microphone is off.'),
    EnginePhase.monitoring => ('Waiting for headphones', 'The microphone is off.'),
    EnginePhase.headphoneDetected || EnginePhase.bluetoothDetected => ('$name connected', 'Checking the connection.'),
    EnginePhase.preparing || EnginePhase.starting => ('Starting', name),
    EnginePhase.active =>
      status.bypass
          ? ('Original sound', 'Noise reduction is off for comparison.')
          : ('Reducing noise', _routeText(status, name)),
    EnginePhase.paused => (
      'Paused',
      status.interruption == null
          ? 'The microphone is off.'
          : 'Another app took over the sound. Resume when you are ready.',
    ),
    EnginePhase.deviceDisconnected => ('$name disconnected', 'Continues when it reconnects within ten minutes.'),
    EnginePhase.interrupted => (
      'Interrupted',
      status.interruption == InterruptionCause.microphoneInUse
          ? 'Another app is using the microphone. This continues when it is free again.'
          : 'A call or another app is using the sound. This continues afterwards.',
    ),
    EnginePhase.recovering => ('Trying again', describeFailure(status.failure)),
    EnginePhase.error => ('Could not start', describeFailure(status.failure)),
    EnginePhase.osRestricted => (
      'Tap Start',
      'Android needs your tap before the microphone can open. If this stays, check the microphone switch in Quick Settings.',
    ),
  };
}

String _routeText(AppStatus status, String name) {
  final route = status.route;
  if (route == null) return name;
  if (route.callLink) return '$name, call quality because its microphone is in use';
  if (route.headsetHasNoMicrophone) return '$name with the phone microphone. These headphones have no usable microphone.';
  return name;
}

String describeFailure(EngineFailure? failure) => switch (failure) {
  EngineFailure.noHeadphones =>
    'Connect headphones first. Through the loudspeaker the microphone would hear its own output and howl.',
  EngineFailure.unsupportedDevice => 'Android offers no usable sound output for these headphones.',
  EngineFailure.microphoneUnavailable => 'The microphone could not be opened. Another app may be using it.',
  EngineFailure.outputUnavailable => 'Sound does not reach the headphones. Reconnect them and try again.',
  EngineFailure.callLinkFailed =>
    'The headset microphone did not connect. Choose the phone microphone, or reconnect the headset.',
  EngineFailure.streamLost => 'The connection to microphone or headphones was lost.',
  EngineFailure.audioFocusDenied => 'A call or another app is using the sound. Try again when it has ended.',
  EngineFailure.blockedByAndroid => 'Android is blocking the microphone. Tap Start with the app open.',
  EngineFailure.permissionMissing => 'The app has no access to the microphone.',
  EngineFailure.internal || null => 'Something went wrong. Try again.',
};

extension SoundModeText on SoundMode {
  String get label => switch (this) {
    SoundMode.natural => 'Natural voice',
    SoundMode.balanced => 'Balanced',
    SoundMode.strong => 'Strong',
    SoundMode.studio => 'Studio voice',
    SoundMode.custom => 'Custom',
  };

  String get description => switch (this) {
    SoundMode.natural => 'Light reduction. Voices stay closest to the original.',
    SoundMode.balanced => 'Clearly less noise with little change to voices.',
    SoundMode.strong => 'Quietest pauses. Voices can sound a little thinner.',
    SoundMode.studio => 'Even loudness and a brighter voice. Slightly less faithful in noise.',
    SoundMode.custom => 'Your own settings.',
  };
}

extension KindText on HeadphoneKind {
  String get label => switch (this) {
    HeadphoneKind.wired => 'Wired headphones',
    HeadphoneKind.usb => 'USB audio',
    HeadphoneKind.bluetooth => 'Bluetooth',
  };
}

extension MicrophoneText on MicrophoneSetting {
  String get label => switch (this) {
    MicrophoneSetting.automatic => 'Automatic',
    MicrophoneSetting.phone => 'Phone',
    MicrophoneSetting.headset => 'Headset',
  };
}

extension EnvironmentText on NoiseEnvironment {
  String get label => switch (this) {
    NoiseEnvironment.quiet => 'Quiet',
    NoiseEnvironment.fan => 'Steady noise',
    NoiseEnvironment.traffic => 'Traffic',
    NoiseEnvironment.wind => 'Wind',
    NoiseEnvironment.hum => 'Mains hum',
    NoiseEnvironment.conversation => 'Voices',
    NoiseEnvironment.mixed => 'Mixed',
  };
}

extension EventText on NativeEventType {
  String get label => switch (this) {
    NativeEventType.deviceConnected => 'Headphones connected',
    NativeEventType.deviceDisconnected => 'Headphones disconnected',
    NativeEventType.bluetoothConnected => 'Bluetooth connected',
    NativeEventType.wiredConnected => 'Cable connected',
    NativeEventType.engineStarting => 'Starting',
    NativeEventType.engineStarted => 'Started',
    NativeEventType.enginePaused => 'Paused',
    NativeEventType.engineStopped => 'Stopped',
    NativeEventType.engineError => 'Error',
    NativeEventType.routeChanged => 'Route chosen',
    NativeEventType.permissionRequired => 'Needs your tap or permission',
    NativeEventType.overlayChanged => 'Floating control',
    NativeEventType.notificationAction => 'Notification button',
    NativeEventType.serviceRecovered => 'Restarted by Android',
    NativeEventType.audioFocusChanged => 'Sound shared with other apps',
  };
}
