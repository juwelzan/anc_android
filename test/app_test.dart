import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart' hide EnginePhase;
import 'package:material_ui/material_ui.dart';
import 'package:software_anc/src/app.dart';
import 'package:software_anc/src/listen/sound_field.dart';
import 'package:software_anc/src/native/engine.dart';
import 'package:software_anc/src/texts.dart';

import 'fake_engine.dart';

Future<FakeEngine> open(WidgetTester tester, AppStatus status, {Size size = const Size(360, 780), double textScale = 1}) async {
  tester.view.physicalSize = size * 3;
  tester.view.devicePixelRatio = 3;
  tester.platformDispatcher.textScaleFactorTestValue = textScale;
  addTearDown(tester.view.reset);
  addTearDown(tester.platformDispatcher.clearAllTestValues);
  final engine = FakeEngine(status);
  await tester.pumpWidget(ProviderScope(overrides: [engineProvider.overrideWithValue(engine)], child: const SoftwareAncApp()));
  await tester.pumpAndSettle();
  return engine;
}

void main() {
  group('Listen', () {
    testWidgets('offers the one step that makes sense in each phase', (tester) async {
      final cases = <EnginePhase, (String, String?)>{
        EnginePhase.standby: ('Start', 'start'),
        EnginePhase.permissionRequired: ('Allow microphone', 'request microphone'),
        EnginePhase.osRestricted: ('Start', 'start'),
        EnginePhase.starting: ('Starting', null),
        EnginePhase.active: ('Pause', 'pause'),
        EnginePhase.paused: ('Resume', 'start'),
        EnginePhase.interrupted: ('Resume', 'start'),
        EnginePhase.error: ('Try again', 'start'),
        EnginePhase.deviceDisconnected: ('Waiting for headphones', null),
      };
      final engine = await open(tester, status(device: wired()));
      for (final MapEntry(key: phase, value: (label, command)) in cases.entries) {
        engine.calls.clear();
        engine.emit(status(phase: phase, device: wired()));
        await tester.pumpAndSettle();
        final button = find.widgetWithText(FilledButton, label);
        expect(button, findsOneWidget, reason: '$phase');
        expect(tester.widget<FilledButton>(button).onPressed == null, command == null, reason: '$phase');
        await tester.tap(button, warnIfMissed: false);
        expect(engine.calls, [?command], reason: '$phase');
      }
    });

    testWidgets('cannot be started without headphones and says why', (tester) async {
      await open(tester, status(phase: EnginePhase.monitoring, connected: []));
      expect(find.text('Waiting for headphones'), findsOneWidget);
      expect(tester.widget<FilledButton>(find.byType(FilledButton)).onPressed, isNull);
    });

    testWidgets('opens the system settings when Android no longer asks for the microphone', (tester) async {
      final engine = await open(tester, status(phase: EnginePhase.permissionRequired, device: wired(), allGranted: false));
      engine.grants = false;
      await tester.tap(find.text('Allow microphone'));
      await tester.pumpAndSettle();
      expect(engine.calls, ['request microphone', 'open appDetails']);
    });

    testWidgets('shows measured values only while a session runs', (tester) async {
      final engine = await open(tester, status(phase: EnginePhase.active, device: buds()));
      expect(find.text('–'), findsNWidgets(4));
      engine.liveData.add(live(1));
      await tester.pumpAndSettle();
      expect(find.text('-47 dB'), findsOneWidget);
      expect(find.text('14 dB'), findsOneWidget);
      expect(find.text('61 ms'), findsOneWidget);
      engine.emit(status(phase: EnginePhase.paused, device: buds()));
      await tester.pumpAndSettle();
      expect(find.text('–'), findsNWidgets(4));
    });

    testWidgets('changes mode, strength and comparison', (tester) async {
      final engine = await open(tester, status(phase: EnginePhase.active, device: buds()));
      await tester.tap(find.text('Natural voice'));
      await tester.ensureVisible(find.text('Hear the original'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Hear the original'));
      expect(engine.calls, ['mode natural', 'bypass true']);
      await tester.drag(find.byType(Slider), const Offset(200, 0));
      expect(engine.lastSound!.strength, greaterThan(0.65));
      expect(engine.lastSound!.mode, SoundMode.custom);
    });

    testWidgets('finds a session that kept running while the app was closed', (tester) async {
      final engine = await open(tester, status(phase: EnginePhase.active, device: buds()));
      await tester.pumpWidget(const SizedBox());
      await tester.pumpWidget(
        ProviderScope(overrides: [engineProvider.overrideWithValue(engine)], child: const SoftwareAncApp()),
      );
      await tester.pumpAndSettle();
      expect(find.text('Reducing noise'), findsOneWidget);
      expect(engine.calls, isEmpty, reason: 'Reopening the app must not start anything');
    });

    test('has words for every phase and failure', () {
      for (final phase in EnginePhase.values) {
        final (title, detail) = describeStatus(status(phase: phase, device: wired()));
        expect(title, isNotEmpty);
        expect(detail, isNotEmpty);
      }
      expect({for (final failure in EngineFailure.values) describeFailure(failure)}, hasLength(EngineFailure.values.length));
    });
  });

  group('Sound history', () {
    test('keeps the newest points in order and never grows', () {
      final history = SoundHistory();
      for (var i = 0; i < 250; i++) {
        history.add(live(i));
      }
      expect(history.input, hasLength(SoundHistory.length));
      expect(history.input[history.at(0)], SoundHistory.heightOf(live(249).inputWave[3]));
      expect(history.input[history.at(4)], SoundHistory.heightOf(live(248).inputWave[3]));
      history.clear();
      expect(history.output, everyElement(0));
    });

    test('maps loudness to height', () {
      expect(SoundHistory.heightOf(0), 0);
      expect(SoundHistory.heightOf(1), 1);
      expect(SoundHistory.heightOf(0.001), closeTo(6 / 66, 1e-9));
    });
  });

  group('Automation', () {
    testWidgets('switches background use and automatic start', (tester) async {
      final engine = await open(tester, status(device: wired()));
      await tester.tap(find.text('Automation'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Ready'));
      await tester.tap(find.widgetWithText(SwitchListTile, 'Bluetooth'));
      expect(engine.calls, ['automation manual', 'kind']);
      expect(engine.lastKind!.kind, HeadphoneKind.bluetooth);
      expect(engine.lastKind!.autoStart, isTrue);
    });

    testWidgets('automatic start is locked unless Smart is chosen', (tester) async {
      await open(tester, status(device: wired(), automation: AutomationSetting.manual));
      await tester.tap(find.text('Automation'));
      await tester.pumpAndSettle();
      final row = find.widgetWithText(SwitchListTile, 'Wired headphones');
      expect(tester.widget<SwitchListTile>(row).onChanged, isNull);
    });

    testWidgets('turning on the floating control leads to its permission', (tester) async {
      final engine = await open(tester, status(allGranted: false));
      await tester.tap(find.text('Automation'));
      await tester.pumpAndSettle();
      await tester.scrollUntilVisible(find.text('Show floating control'), 200, scrollable: find.byType(Scrollable).first);
      await tester.tap(find.text('Show floating control'));
      expect(engine.lastCapsule!.enabled, isTrue);
      expect(engine.calls, ['capsule', 'open overlay']);
      expect(find.text('Opacity'), findsNothing);
    });
  });

  group('Headphones', () {
    testWidgets('gives a connected device its own settings', (tester) async {
      final engine = await open(tester, status(device: buds()));
      await tester.tap(find.text('Headphones'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Galaxy Buds2'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Yes').last);
      expect(engine.lastDevice!.autoStart, isTrue);
      await tester.tap(find.text('Own sound settings'));
      expect(engine.lastDevice!.sound!.mode, SoundMode.balanced);
      expect(find.text('Forget this device'), findsNothing);
    });

    testWidgets('forgets a device', (tester) async {
      final known = DeviceSettings(key: 'k', kind: HeadphoneKind.usb, name: 'Desk DAC', lastUsed: 5);
      final engine = await open(tester, status(devices: [known]));
      await tester.tap(find.text('Headphones'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Desk DAC'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Forget this device'));
      await tester.pumpAndSettle();
      expect(engine.calls, ['forget k']);
      expect(find.text('Forget this device'), findsNothing);
    });
  });

  group('Diagnostics', () {
    testWidgets('shows measurements, phone and events', (tester) async {
      final engine = await open(tester, status(phase: EnginePhase.active, device: buds()));
      await tester.tap(find.text('Diagnostics'));
      await tester.pumpAndSettle();
      engine.liveData.add(live(1, underruns: 3));
      await tester.pumpAndSettle();
      final list = find.byType(Scrollable).first;
      await tester.scrollUntilVisible(find.text('61.4 ms'), 150, scrollable: list);
      expect(find.text('11.6 %'), findsOneWidget);
      engine.events.add(NativeEvent(type: NativeEventType.enginePaused, detail: 'By the user', timeMillis: 3000));
      await tester.pumpAndSettle();
      await tester.scrollUntilVisible(find.textContaining('By the user'), 250, scrollable: list);
    });
  });

  group('Onboarding', () {
    testWidgets('asks for one permission at a time, after explaining it', (tester) async {
      final engine = await open(
        tester,
        status(phase: EnginePhase.disabled, automation: AutomationSetting.off, allGranted: false, onboardingDone: false),
      );
      expect(engine.calls, isEmpty);
      await tester.tap(find.text('Continue'));
      await tester.pumpAndSettle();
      expect(find.text('The microphone'), findsOneWidget);
      expect(engine.calls, isEmpty);
      await tester.tap(find.text('Allow microphone'));
      await tester.pumpAndSettle();
      expect(engine.calls, ['request microphone']);
      for (var i = 0; i < 5; i++) {
        await tester.tap(find.text('Not now'));
        await tester.pumpAndSettle();
      }
      expect(engine.calls, ['request microphone', 'onboarded'], reason: 'Skipped steps must not ask for anything');
    });
  });

  group('Layout', () {
    for (final (name, size, scale) in [
      ('small phone', const Size(320, 568), 1.0),
      ('large text', const Size(360, 780), 1.6),
      ('landscape', const Size(780, 360), 1.0),
    ]) {
      testWidgets('fits a $name', (tester) async {
        await open(
          tester,
          status(phase: EnginePhase.paused, device: buds(), capsule: true),
          size: size,
          textScale: scale,
        );
        for (final page in ['Automation', 'Headphones', 'Diagnostics', 'Listen']) {
          await tester.tap(find.descendant(of: find.byType(NavigationBar), matching: find.text(page)));
          await tester.pumpAndSettle();
          expect(tester.takeException(), isNull, reason: page);
        }
        await tester.scrollUntilVisible(find.text('All sound settings'), 100, scrollable: find.byType(Scrollable).first);
        await tester.tap(find.text('All sound settings'));
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
      });
    }
  });
}
