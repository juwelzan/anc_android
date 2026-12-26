import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../native/engine.dart';
import '../texts.dart';
import '../theme.dart';
import '../widgets.dart';

/// Measurements of the running session, what this phone can do, and what happened lately.
class DiagnosticsPage extends ConsumerWidget {
  const DiagnosticsPage({super.key, required this.status});

  final AppStatus status;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final live = status.phase == EnginePhase.active ? ref.watch(liveProvider).value : null;
    final phone = ref.watch(phoneInfoProvider).value;
    final events = ref.watch(eventsProvider).value ?? const [];
    return PageBody(
      title: 'Diagnostics',
      children: [
        if (live == null)
          const Section(
            title: 'Performance',
            children: [ActionRow(title: 'Nothing is running', detail: 'Start a session to measure delay and processor load.')],
          )
        else ...[
          _Spectrum(live: live),
          _Performance(live: live),
          _Signal(live: live, status: status),
        ],
        if (phone != null) _Phone(phone: phone),
        Section(
          title: 'Events',
          children: [
            if (events.isEmpty) const ActionRow(title: 'Nothing has happened yet'),
            for (final event in events.take(30)) _EventRow(event: event),
          ],
        ),
      ],
    );
  }
}

class _Performance extends StatelessWidget {
  const _Performance({required this.live});

  final LiveData live;

  @override
  Widget build(BuildContext context) {
    String load(double micros) => '${(100 * micros / live.blockMicros).toStringAsFixed(1)} %';
    return Section(
      title: 'Performance',
      note:
          'Delay is calculated from the time stamps Android gives for microphone and output. '
          'It does not include the radio link of Bluetooth headphones that Android does not know about.',
      children: [
        ValueRow(
          'Delay, microphone to headphones',
          live.latencyMs == null ? 'Not reported' : '${live.latencyMs!.toStringAsFixed(1)} ms',
        ),
        ValueRow('Waiting in the output buffer', '${live.bufferMs.toStringAsFixed(1)} ms'),
        ValueRow('Low delay output', live.lowLatencyOutput ? 'Yes' : 'Refused by Android', warning: !live.lowLatencyOutput),
        ValueRow('Processing time used, average', load(live.processingMeanMicros)),
        ValueRow(
          'Processing time used, 99 of 100 blocks',
          load(live.processingP99Micros),
          warning: live.processingP99Micros > 0.7 * live.blockMicros,
        ),
        ValueRow('Gaps in the sound', '${live.underruns}', warning: live.underruns > 0),
        ValueRow('Blocks skipped to catch up', '${live.droppedBlocks}', warning: live.droppedBlocks > 0),
      ],
    );
  }
}

class _Signal extends StatelessWidget {
  const _Signal({required this.live, required this.status});

  final LiveData live;
  final AppStatus status;

  @override
  Widget build(BuildContext context) => Section(
    title: 'Signal',
    children: [
      ValueRow('Microphone', live.inputName.isEmpty ? 'Not reported' : live.inputName),
      ValueRow('Output', live.outputName.isEmpty ? 'Not reported' : live.outputName),
      ValueRow('Sample rate', '${live.sampleRate} Hz${status.route?.callLink ?? false ? ', call link' : ''}'),
      ValueRow('Sound let through', live.muted ? 'No, output is not confirmed' : 'Yes', warning: live.muted),
      ValueRow('Input level', '${live.inputDb.round()} dB, peak ${live.inputPeakDb.round()} dB'),
      ValueRow('Output level', '${live.outputDb.round()} dB'),
      ValueRow('Background noise', '${live.noiseDb.round()} dB'),
      ValueRow('Surroundings', '${live.environment.label}, ${(live.environmentConfidence * 100).round()} % sure'),
      ValueRow('Mains hum', live.mainsHz == 0 ? 'None' : '${live.mainsHz.round()} Hz, filtered'),
      ValueRow('Overloaded samples', '${live.clippedSamples}', warning: live.clippedSamples > 0),
      ValueRow('Feedback stopped', '${live.howlDetections} times', warning: live.howlDetections > 0),
    ],
  );
}

class _Phone extends StatelessWidget {
  const _Phone({required this.phone});

  final PhoneInfo phone;

  @override
  Widget build(BuildContext context) => Section(
    title: 'This phone',
    children: [
      ValueRow('Model', phone.model),
      ValueRow('Android', '${phone.androidVersion} (API ${phone.apiLevel})'),
      ValueRow('Low delay audio promised by the maker', phone.lowLatencyAudio ? 'Yes' : 'No'),
      ValueRow('Native output', '${phone.outputSampleRate} Hz, ${phone.outputBurst} samples at a time'),
      ValueRow('Choosing a Bluetooth microphone', phone.callLinkSelection ? 'Supported' : 'Older method'),
      ValueRow('Notices when Android mutes the microphone', phone.silenceDetection ? 'Yes' : 'No'),
      ValueRow('Extra background limits by the maker', phone.hasAutostartSetting ? 'Yes, Autostart' : 'None found'),
    ],
  );
}

class _EventRow extends StatelessWidget {
  const _EventRow({required this.event});

  final NativeEvent event;

  @override
  Widget build(BuildContext context) {
    final time = DateTime.fromMillisecondsSinceEpoch(event.timeMillis);
    String two(int value) => value.toString().padLeft(2, '0');
    return ValueRow(
      event.detail.isEmpty ? event.type.label : '${event.type.label}\n${event.detail}',
      '${two(time.hour)}:${two(time.minute)}:${two(time.second)}',
    );
  }
}

/// Level per frequency: what came in, the noise estimate, and what went out.
class _Spectrum extends StatelessWidget {
  const _Spectrum({required this.live});

  final LiveData live;

  @override
  Widget build(BuildContext context) => Section(
    title: 'Spectrum',
    note: 'Filled: sound after noise reduction. Behind it: the microphone. Line: the estimated noise. 80 Hz to 12 kHz.',
    children: [
      Padding(
        padding: const EdgeInsets.all(20),
        child: SizedBox(
          height: 140,
          child: CustomPaint(size: Size.infinite, painter: _SpectrumPainter(live, context.sound)),
        ),
      ),
    ],
  );
}

class _SpectrumPainter extends CustomPainter {
  _SpectrumPainter(this.live, this.colors);

  final LiveData live;
  final SoundColors colors;

  static double _height(double db) => ((db + 100) / 80).clamp(0.0, 1.0);

  @override
  void paint(Canvas canvas, Size size) {
    final count = live.inputBands.length;
    final step = size.width / count;
    void bars(List<double> levels, Paint paint) {
      for (var i = 0; i < count; i++) {
        final height = _height(levels[i]) * size.height;
        canvas.drawRRect(
          RRect.fromLTRBAndCorners(
            i * step + 1,
            size.height - height,
            (i + 1) * step - 1,
            size.height,
            topLeft: const Radius.circular(2),
            topRight: const Radius.circular(2),
          ),
          paint,
        );
      }
    }

    bars(live.inputBands, Paint()..color = colors.noise.withValues(alpha: 0.42));
    bars(live.outputBands, Paint()..color = colors.voice);
    final path = Path();
    for (var i = 0; i < count; i++) {
      final point = Offset((i + 0.5) * step, size.height * (1 - _height(live.noiseBands[i])));
      i == 0 ? path.moveTo(point.dx, point.dy) : path.lineTo(point.dx, point.dy);
    }
    canvas.drawPath(
      path,
      Paint()
        ..color = colors.muted
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2,
    );
  }

  @override
  bool shouldRepaint(_SpectrumPainter old) => old.live != live || old.colors != colors;
}
