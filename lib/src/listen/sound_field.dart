import 'dart:math' as math;

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../native/engine.dart';
import '../theme.dart';

/// The last seconds of sound. The inner shape is what reached the headphones, the haze around it is
/// what was removed. Both are measured at the same moment, so the gap is the effect of the app.
class SoundField extends ConsumerStatefulWidget {
  const SoundField({super.key, required this.active});

  final bool active;

  @override
  ConsumerState<SoundField> createState() => _SoundFieldState();
}

class _SoundFieldState extends ConsumerState<SoundField> {
  final _history = SoundHistory();

  @override
  void didUpdateWidget(SoundField old) {
    super.didUpdateWidget(old);
    if (old.active && !widget.active) _history.clear();
  }

  @override
  Widget build(BuildContext context) {
    ref.listen(liveProvider, (_, next) {
      if (next.value case final live? when widget.active) _history.add(live);
    });
    return Semantics(
      label: widget.active ? 'Live sound: kept voice and removed noise' : 'No sound, the microphone is off',
      child: RepaintBoundary(
        child: CustomPaint(
          size: Size.infinite,
          painter: _FieldPainter(_history, context.sound),
        ),
      ),
    );
  }
}

/// Heights from 0 to 1 of the latest points, in a ring that never grows.
class SoundHistory extends ChangeNotifier {
  static const length = 400;
  final input = List.filled(length, 0.0);
  final output = List.filled(length, 0.0);
  int _next = 0;

  void add(LiveData live) {
    for (var i = 0; i < live.inputWave.length; i++) {
      input[_next] = heightOf(live.inputWave[i]);
      output[_next] = heightOf(live.outputWave[i]);
      _next = (_next + 1) % length;
    }
    notifyListeners();
  }

  void clear() {
    input.fillRange(0, length, 0);
    output.fillRange(0, length, 0);
    notifyListeners();
  }

  /// Index of the point that is [age] steps old.
  int at(int age) => (_next - 1 - age + 2 * length) % length;

  /// Loudness steps look even to the ear only on a logarithmic scale; this one covers 66 dB.
  static double heightOf(double amplitude) =>
      amplitude <= 0 ? 0 : (1 + math.log(amplitude) / math.ln10 * 20 / 66).clamp(0.0, 1.0);
}

class _FieldPainter extends CustomPainter {
  _FieldPainter(this.history, this.colors) : super(repaint: history);

  final SoundHistory history;
  final SoundColors colors;

  @override
  void paint(Canvas canvas, Size size) {
    final middle = size.height / 2;
    canvas.drawLine(
      Offset(0, middle),
      Offset(size.width, middle),
      Paint()
        ..color = colors.line
        ..strokeWidth = 1.5,
    );
    _shape(canvas, size, history.input, Paint()..color = colors.noise.withValues(alpha: 0.42));
    _shape(canvas, size, history.output, Paint()..color = colors.voice);
  }

  void _shape(Canvas canvas, Size size, List<double> heights, Paint paint) {
    final middle = size.height / 2;
    final step = size.width / (SoundHistory.length - 1);
    final path = Path()..moveTo(size.width, middle);
    for (var age = 0; age < SoundHistory.length; age++) {
      path.lineTo(size.width - age * step, middle - heights[history.at(age)] * middle);
    }
    for (var age = SoundHistory.length - 1; age >= 0; age--) {
      path.lineTo(size.width - age * step, middle + heights[history.at(age)] * middle);
    }
    canvas.drawPath(path..close(), paint);
  }

  @override
  bool shouldRepaint(_FieldPainter old) => old.colors != colors;
}
