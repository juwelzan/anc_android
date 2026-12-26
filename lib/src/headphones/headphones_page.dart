import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../native/engine.dart';
import '../texts.dart';
import '../widgets.dart';

/// Settings per kind of headphones and per remembered device.
class HeadphonesPage extends ConsumerWidget {
  const HeadphonesPage({super.key, required this.status});

  final AppStatus status;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final engine = ref.read(engineProvider);
    final connected = {for (final device in status.connected) device.key};
    // A device is remembered after its first session, but can be set up as soon as it is connected.
    final known = {for (final device in status.devices) device.key};
    final devices = [
      for (final device in status.connected)
        if (!known.contains(device.key)) DeviceSettings(key: device.key, kind: device.kind, name: device.name, lastUsed: 0),
      ...status.devices,
    ];
    return PageBody(
      title: 'Headphones',
      children: [
        Section(
          title: 'Your devices',
          note: devices.isEmpty ? null : 'Settings of a device win over the settings of its kind.',
          children: [
            if (devices.isEmpty)
              const ActionRow(
                title: 'No headphones yet',
                detail: 'Connect headphones with a cable, USB or Bluetooth. They appear here.',
              ),
            for (final device in devices)
              ActionRow(
                title: device.name,
                detail: [
                  device.kind.label,
                  if (connected.contains(device.key)) 'connected',
                  if (device.sound case final sound?) sound.mode.label,
                ].join(', '),
                onTap: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => DevicePage(initial: device))),
              ),
          ],
        ),
        for (final kind in status.kinds)
          Section(
            title: kind.kind.label,
            children: [
              ChoiceRow(
                title: 'Microphone',
                detail: microphoneHint(kind.kind, kind.microphone),
                choices: {for (final choice in MicrophoneSetting.values) choice: choice.label},
                value: kind.microphone,
                onChanged: (value) => engine.setKind(
                  KindSettings(kind: kind.kind, autoStart: kind.autoStart, microphone: value, sound: kind.sound),
                ),
              ),
              SwitchRow(
                title: 'Own sound settings',
                detail: kind.sound == null
                    ? 'Uses the main settings.'
                    : 'Remembers changes separately. Now: ${kind.sound!.mode.label}.',
                value: kind.sound != null,
                onChanged: (value) => engine.setKind(
                  KindSettings(
                    kind: kind.kind,
                    autoStart: kind.autoStart,
                    microphone: kind.microphone,
                    sound: value ? status.sound : null,
                  ),
                ),
              ),
            ],
          ),
      ],
    );
  }
}

String microphoneHint(HeadphoneKind kind, MicrophoneSetting? choice) => switch ((kind, choice)) {
  (HeadphoneKind.bluetooth, MicrophoneSetting.headset) =>
    'Uses the call link of the headset. Sound has telephone quality while it is open.',
  (HeadphoneKind.bluetooth, _) => 'Uses the phone microphone, so that Bluetooth can keep its full sound quality.',
  (_, MicrophoneSetting.phone) => 'Uses the phone microphone even if the headset has one.',
  _ => 'Uses the headset microphone if there is one, otherwise the phone.',
};

class DevicePage extends ConsumerWidget {
  const DevicePage({super.key, required this.initial});

  final DeviceSettings initial;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final status = ref.watch(statusProvider).value;
    if (status == null) return const Scaffold();
    final engine = ref.read(engineProvider);
    final stored = status.devices.where((device) => device.key == initial.key).firstOrNull;
    final device = stored ?? initial;
    void save({required bool? autoStart, required MicrophoneSetting? microphone, required SoundSettings? sound}) =>
        engine.setDevice(
          DeviceSettings(
            key: device.key,
            kind: device.kind,
            name: device.name,
            lastUsed: device.lastUsed,
            autoStart: autoStart,
            microphone: microphone,
            sound: sound,
          ),
        );
    final info = status.connected.where((other) => other.key == device.key).firstOrNull;
    return Scaffold(
      appBar: AppBar(title: Text(device.name)),
      body: ListView(
        padding: const EdgeInsets.only(top: 12, bottom: 24),
        children: [
          if (info != null)
            Section(
              title: 'Connected now',
              children: [
                ValueRow('Microphone', info.hasMicrophone ? 'Yes' : 'None'),
                ValueRow('Output', info.hasMediaOutput ? 'Media quality' : 'Call quality only'),
              ],
            ),
          Section(
            title: 'For this device',
            children: [
              ChoiceRow<bool?>(
                title: 'Start by itself',
                detail: 'Works while Automation is set to Smart.',
                choices: const {null: 'As its kind', true: 'Yes', false: 'No'},
                value: device.autoStart,
                onChanged: (value) => save(autoStart: value, microphone: device.microphone, sound: device.sound),
              ),
              ChoiceRow<MicrophoneSetting?>(
                title: 'Microphone',
                detail: microphoneHint(
                  device.kind,
                  device.microphone ?? status.kinds.firstWhere((kind) => kind.kind == device.kind).microphone,
                ),
                choices: const {null: 'As its kind', MicrophoneSetting.phone: 'Phone', MicrophoneSetting.headset: 'Headset'},
                value: device.microphone == MicrophoneSetting.automatic ? null : device.microphone,
                onChanged: (value) => save(autoStart: device.autoStart, microphone: value, sound: device.sound),
              ),
              SwitchRow(
                title: 'Own sound settings',
                detail: device.sound == null
                    ? 'Uses the same sound as other devices.'
                    : 'Changes made while it is connected stay with it. Now: ${device.sound!.mode.label}.',
                value: device.sound != null,
                onChanged: (value) =>
                    save(autoStart: device.autoStart, microphone: device.microphone, sound: value ? status.sound : null),
              ),
            ],
          ),
          if (stored != null)
            Section(
              title: 'Remembered',
              note: 'The app stores the name, these settings and a scrambled identifier. No pairing data.',
              children: [
                ActionRow(
                  title: 'Forget this device',
                  trailing: const Icon(Icons.delete_outline),
                  onTap: () {
                    engine.forgetDevice(device.key);
                    Navigator.of(context).pop();
                  },
                ),
              ],
            ),
        ],
      ),
    );
  }
}
