import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../native/engine.dart';
import '../texts.dart';
import '../theme.dart';
import '../widgets.dart';

/// What happens without the app on screen: automatic start, floating control, background rules.
class AutomationPage extends ConsumerWidget {
  const AutomationPage({super.key, required this.status});

  final AppStatus status;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final engine = ref.read(engineProvider);
    final phone = ref.watch(phoneInfoProvider).value;
    final permissions = status.permissions;
    return PageBody(
      title: 'Automation',
      children: [
        Section(
          title: 'In the background',
          note: switch (status.automation) {
            AutomationSetting.off =>
              'Nothing runs unless you start it in the app. A session you started continues when you leave the app.',
            AutomationSetting.manual =>
              'The app stays ready behind a notification. You start it from there, from the floating control or in the app.',
            AutomationSetting.smart =>
              'The app stays ready behind a notification and starts by itself when headphones chosen below connect. '
                  'The microphone stays off until then.',
          },
          children: [
            Padding(
              padding: const EdgeInsets.all(20),
              child: ChoiceBar(
                choices: const {
                  AutomationSetting.off: 'Off',
                  AutomationSetting.manual: 'Ready',
                  AutomationSetting.smart: 'Smart',
                },
                value: status.automation,
                onChanged: engine.setAutomation,
              ),
            ),
          ],
        ),
        Section(
          title: 'Start by itself with',
          note: status.automation == AutomationSetting.smart
              ? 'Exceptions for single devices are under Headphones.'
              : 'Works only while the setting above is Smart.',
          children: [
            for (final kind in status.kinds)
              SwitchRow(
                title: kind.kind.label,
                detail: kind.kind == HeadphoneKind.bluetooth
                    ? 'Bluetooth delays sound, often by more than 0.1 seconds. You may hear nearby voices twice.'
                    : null,
                value: kind.autoStart,
                onChanged: status.automation != AutomationSetting.smart
                    ? null
                    : (value) => engine.setKind(
                        KindSettings(kind: kind.kind, autoStart: value, microphone: kind.microphone, sound: kind.sound),
                      ),
              ),
          ],
        ),
        Section(
          title: 'When headphones disconnect',
          children: [
            ChoiceRow(
              title: status.onDisconnect == DisconnectSetting.stop
                  ? 'The session ends.'
                  : 'The session waits ten minutes for them to return.',
              choices: const {DisconnectSetting.stop: 'Stop', DisconnectSetting.pause: 'Wait'},
              value: status.onDisconnect,
              onChanged: engine.setDisconnectAction,
            ),
          ],
        ),
        _Capsule(status: status),
        Section(
          title: 'Permissions',
          children: [
            _Permission(
              title: 'Microphone',
              purpose: 'Needed for everything. Sound is processed on this phone and never stored.',
              granted: permissions.microphone,
              onAllow: () => _request(engine, AppPermission.microphone, SystemPage.appDetails),
            ),
            _Permission(
              title: 'Notifications',
              purpose:
                  'Shows whether the microphone is on, with controls. Without it you only see this in the list of active apps.',
              granted: permissions.notifications,
              onAllow: () => _request(engine, AppPermission.notifications, SystemPage.notifications),
            ),
            _Permission(
              title: 'Nearby devices',
              purpose: 'Needed for the microphone of Bluetooth headsets. Bluetooth listening works without it.',
              granted: permissions.bluetooth,
              onAllow: () => _request(engine, AppPermission.bluetooth, SystemPage.appDetails),
            ),
            _Permission(
              title: 'Display over other apps',
              purpose: 'Needed only for the floating control.',
              granted: permissions.overlay,
              onAllow: () => engine.openSystemPage(SystemPage.overlay),
            ),
          ],
        ),
        Section(
          title: 'If it stops in the background',
          note:
              'After a restart of the phone, open the app or tap Start once before it can use the microphone again. '
              'If you force the app to stop, it stays off until you open it.',
          children: [
            if (phone?.hasAutostartSetting ?? false)
              ActionRow(
                title: 'Allow autostart',
                detail: 'This phone ends background apps unless Autostart is on for them.',
                onTap: () => engine.openSystemPage(SystemPage.autostart),
              ),
            ActionRow(
              title: 'Battery saving',
              detail: permissions.batteryUnrestricted
                  ? 'Android does not restrict this app.'
                  : 'Usually no change is needed. If sessions stop with the screen off, remove the restriction for this app.',
              onTap: () => engine.openSystemPage(SystemPage.battery),
            ),
            const ActionRow(
              title: 'Quick Settings tile',
              detail: 'Edit the Quick Settings panel and add “Software ANC” to switch background use on and off from anywhere.',
            ),
          ],
        ),
      ],
    );
  }

  /// Shows Android's dialog. When Android no longer offers it, opens the page where it can be changed.
  static Future<void> _request(SmartAudioApi engine, AppPermission permission, SystemPage fallback) async {
    if (!await engine.requestPermission(permission)) await engine.openSystemPage(fallback);
  }
}

class _Permission extends StatelessWidget {
  const _Permission({required this.title, required this.purpose, required this.granted, required this.onAllow});

  final String title;
  final String purpose;
  final bool granted;
  final VoidCallback onAllow;

  @override
  Widget build(BuildContext context) => ActionRow(
    title: title,
    detail: purpose,
    trailing: granted
        ? Icon(Icons.check, color: context.sound.voice, semanticLabel: 'Allowed')
        : OutlinedButton(onPressed: onAllow, child: const Text('Allow')),
  );
}

class _Capsule extends ConsumerWidget {
  const _Capsule({required this.status});

  final AppStatus status;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final engine = ref.read(engineProvider);
    final capsule = status.capsule;
    final usable = capsule.enabled && status.permissions.overlay;
    void change({
      bool? enabled,
      bool? showOnConnect,
      int? autoHide,
      bool? startExpanded,
      MotionSetting? motion,
      double? opacity,
    }) => engine.setCapsule(
      CapsuleOptions(
        enabled: enabled ?? capsule.enabled,
        showOnConnect: showOnConnect ?? capsule.showOnConnect,
        autoHideSeconds: autoHide ?? capsule.autoHideSeconds,
        startExpanded: startExpanded ?? capsule.startExpanded,
        motion: motion ?? capsule.motion,
        opacity: opacity ?? capsule.opacity,
      ),
    );
    return Section(
      title: 'Floating control',
      note: 'A small pill above other apps while a session runs. Tap it for controls, drag it to move it.',
      children: [
        SwitchRow(
          title: 'Show floating control',
          detail: capsule.enabled && !status.permissions.overlay
              ? 'Waiting for your permission to display over other apps.'
              : null,
          value: capsule.enabled,
          onChanged: (value) {
            change(enabled: value);
            if (value && !status.permissions.overlay) engine.openSystemPage(SystemPage.overlay);
          },
        ),
        if (usable) ...[
          SwitchRow(
            title: 'Show when headphones connect',
            value: capsule.showOnConnect,
            onChanged: (value) => change(showOnConnect: value),
          ),
          SwitchRow(
            title: 'Open with all controls',
            value: capsule.startExpanded,
            onChanged: (value) => change(startExpanded: value),
          ),
          SliderRow(
            title: 'Hide without a session after',
            value: capsule.autoHideSeconds.toDouble(),
            min: 0,
            max: 60,
            divisions: 30,
            format: (value) => value == 0 ? 'Never' : '${value.round()} s',
            onChanged: (value) => change(autoHide: value.round()),
          ),
          SliderRow(
            title: 'Opacity',
            value: capsule.opacity,
            min: 0.4,
            max: 1,
            divisions: 12,
            format: (value) => '${(value * 100).round()} %',
            onChanged: (value) => change(opacity: value),
          ),
          ChoiceRow(
            title: 'Motion',
            choices: const {MotionSetting.off: 'Off', MotionSetting.reduced: 'Less', MotionSetting.full: 'Full'},
            value: capsule.motion,
            onChanged: (value) => change(motion: value),
          ),
          ActionRow(title: 'Move back to the top', onTap: engine.resetCapsulePosition),
        ],
      ],
    );
  }
}
