import 'package:material_ui/material_ui.dart';

/// Two hues carry meaning everywhere: [voice] is sound that is kept, [noise] is sound that is
/// removed. Everything else is ink on a quiet surface.
@immutable
class SoundColors extends ThemeExtension<SoundColors> {
  const SoundColors({required this.voice, required this.noise, required this.muted, required this.line});

  final Color voice;
  final Color noise;
  final Color muted;
  final Color line;

  static const light = SoundColors(
    voice: Color(0xFF0F7A69),
    noise: Color(0xFFB9531B),
    muted: Color(0xFF56656A),
    line: Color(0xFFD3DAD9),
  );
  static const dark = SoundColors(
    voice: Color(0xFF63E0C4),
    noise: Color(0xFFF2935A),
    muted: Color(0xFF93A3A3),
    line: Color(0xFF263031),
  );

  @override
  SoundColors copyWith({Color? voice, Color? noise, Color? muted, Color? line}) =>
      SoundColors(voice: voice ?? this.voice, noise: noise ?? this.noise, muted: muted ?? this.muted, line: line ?? this.line);

  @override
  SoundColors lerp(SoundColors? other, double t) => other == null
      ? this
      : SoundColors(
          voice: Color.lerp(voice, other.voice, t)!,
          noise: Color.lerp(noise, other.noise, t)!,
          muted: Color.lerp(muted, other.muted, t)!,
          line: Color.lerp(line, other.line, t)!,
        );
}

extension ThemeLookup on BuildContext {
  SoundColors get sound => Theme.of(this).extension<SoundColors>()!;
  TextTheme get text => Theme.of(this).textTheme;
  ColorScheme get colors => Theme.of(this).colorScheme;
}

ThemeData buildTheme(Brightness brightness) {
  final dark = brightness == Brightness.dark;
  final sound = dark ? SoundColors.dark : SoundColors.light;
  final ink = dark ? const Color(0xFFE9F0EE) : const Color(0xFF12191B);
  final ground = dark ? const Color(0xFF0C1112) : const Color(0xFFEFF2F1);
  final surface = dark ? const Color(0xFF151C1D) : const Color(0xFFFFFFFF);
  final onVoice = dark ? const Color(0xFF06211B) : Colors.white;
  final scheme = ColorScheme(
    brightness: brightness,
    primary: sound.voice,
    onPrimary: onVoice,
    primaryContainer: dark ? const Color(0xFF1C443C) : const Color(0xFFCBE8E1),
    onPrimaryContainer: ink,
    secondary: sound.voice,
    onSecondary: onVoice,
    secondaryContainer: dark ? const Color(0xFF1C443C) : const Color(0xFFCBE8E1),
    onSecondaryContainer: ink,
    tertiary: sound.noise,
    onTertiary: dark ? const Color(0xFF2B1204) : Colors.white,
    error: sound.noise,
    onError: dark ? const Color(0xFF2B1204) : Colors.white,
    surface: ground,
    onSurface: ink,
    onSurfaceVariant: sound.muted,
    surfaceContainerLowest: ground,
    surfaceContainerLow: surface,
    surfaceContainer: surface,
    surfaceContainerHigh: surface,
    surfaceContainerHighest: dark ? const Color(0xFF222C2D) : const Color(0xFFE2E8E6),
    outline: sound.muted,
    outlineVariant: sound.line,
  );
  final base = ThemeData(colorScheme: scheme, scaffoldBackgroundColor: ground);
  final plain = base.textTheme.apply(bodyColor: ink, displayColor: ink);
  final text = plain.copyWith(
    headlineLarge: plain.headlineLarge!.copyWith(fontSize: 34, height: 1.12, fontWeight: FontWeight.w600, letterSpacing: -0.8),
    titleLarge: plain.titleLarge!.copyWith(fontSize: 24, height: 1.2, fontWeight: FontWeight.w600, letterSpacing: -0.4),
    titleMedium: plain.titleMedium!.copyWith(letterSpacing: 0, fontSize: 16, height: 1.35, fontWeight: FontWeight.w600),
    bodyLarge: plain.bodyLarge!.copyWith(letterSpacing: 0, fontSize: 16, height: 1.4),
    bodyMedium: plain.bodyMedium!.copyWith(letterSpacing: 0, color: sound.muted, fontSize: 14, height: 1.42),
    labelLarge: plain.labelLarge!.copyWith(letterSpacing: 0, fontSize: 15, fontWeight: FontWeight.w600),
    labelMedium: plain.labelMedium!.copyWith(letterSpacing: 0, color: sound.muted, fontSize: 13, height: 1.3),
  );
  return base.copyWith(
    textTheme: text,
    extensions: [sound],
    dividerTheme: DividerThemeData(color: sound.line, space: 1, thickness: 1),
    appBarTheme: AppBarTheme(
      backgroundColor: ground,
      surfaceTintColor: Colors.transparent,
      scrolledUnderElevation: 0,
      titleTextStyle: text.titleMedium,
      foregroundColor: ink,
    ),
    navigationBarTheme: NavigationBarThemeData(
      backgroundColor: ground,
      surfaceTintColor: Colors.transparent,
      height: 68,
      labelTextStyle: WidgetStatePropertyAll(text.labelMedium!.copyWith(fontSize: 12)),
    ),
    sliderTheme: const SliderThemeData(trackHeight: 6, showValueIndicator: ShowValueIndicator.never),
  );
}

/// Digits of equal width, so that changing values do not jitter.
const figures = [FontFeature.tabularFigures()];
