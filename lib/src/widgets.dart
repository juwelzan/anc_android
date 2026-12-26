import 'package:material_ui/material_ui.dart';

import 'theme.dart';

/// A titled group of settings on one surface.
class Section extends StatelessWidget {
  const Section({super.key, required this.title, this.note, required this.children});

  final String title;
  final String? note;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 28),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(20, 0, 20, 10),
          child: Semantics(header: true, child: Text(title, style: context.text.titleMedium)),
        ),
        Material(
          color: context.colors.surfaceContainerLow,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              for (final (i, child) in children.indexed) ...[if (i > 0) const Divider(indent: 20), child],
            ],
          ),
        ),
        if (note case final note?)
          Padding(
            padding: const EdgeInsets.fromLTRB(20, 10, 20, 0),
            child: Text(note, style: context.text.bodyMedium),
          ),
      ],
    ),
  );
}

class SwitchRow extends StatelessWidget {
  const SwitchRow({super.key, required this.title, this.detail, required this.value, required this.onChanged});

  final String title;
  final String? detail;
  final bool value;
  final ValueChanged<bool>? onChanged;

  @override
  Widget build(BuildContext context) => SwitchListTile(
    contentPadding: const EdgeInsets.symmetric(horizontal: 20, vertical: 2),
    title: Text(title, style: context.text.bodyLarge),
    subtitle: detail == null ? null : Text(detail!, style: context.text.bodyMedium),
    value: value,
    onChanged: onChanged,
  );
}

/// A row that opens something or offers one action.
class ActionRow extends StatelessWidget {
  const ActionRow({super.key, required this.title, this.detail, this.trailing, this.onTap});

  final String title;
  final String? detail;
  final Widget? trailing;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) => ListTile(
    contentPadding: const EdgeInsets.symmetric(horizontal: 20, vertical: 2),
    title: Text(title, style: context.text.bodyLarge),
    subtitle: detail == null ? null : Text(detail!, style: context.text.bodyMedium),
    trailing: trailing ?? (onTap == null ? null : const Icon(Icons.chevron_right)),
    onTap: onTap,
  );
}

/// Exactly one of a few choices.
class ChoiceRow<T> extends StatelessWidget {
  const ChoiceRow({
    super.key,
    required this.title,
    this.detail,
    required this.choices,
    required this.value,
    required this.onChanged,
  });

  final String title;
  final String? detail;
  final Map<T, String> choices;
  final T value;
  final ValueChanged<T> onChanged;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.fromLTRB(20, 12, 20, 14),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(title, style: context.text.bodyLarge),
        if (detail != null) Text(detail!, style: context.text.bodyMedium),
        const SizedBox(height: 10),
        ChoiceBar(choices: choices, value: value, onChanged: onChanged),
      ],
    ),
  );
}

class ChoiceBar<T> extends StatelessWidget {
  const ChoiceBar({super.key, required this.choices, required this.value, required this.onChanged});

  final Map<T, String> choices;
  final T value;
  final ValueChanged<T> onChanged;

  @override
  Widget build(BuildContext context) => SizedBox(
    width: double.infinity,
    child: SegmentedButton<T>(
      showSelectedIcon: false,
      segments: [
        for (final MapEntry(:key, :value) in choices.entries)
          ButtonSegment(
            value: key,
            label: Text(value, maxLines: 1, overflow: TextOverflow.ellipsis),
          ),
      ],
      selected: {value},
      onSelectionChanged: (selection) => onChanged(selection.single),
    ),
  );
}

/// A slider that names its value. Sends changes in [divisions] steps while it moves.
class SliderRow extends StatelessWidget {
  const SliderRow({
    super.key,
    required this.title,
    this.detail,
    required this.value,
    required this.min,
    required this.max,
    required this.divisions,
    required this.format,
    required this.onChanged,
  });

  final String title;
  final String? detail;
  final double value;
  final double min;
  final double max;
  final int divisions;
  final String Function(double) format;
  final ValueChanged<double>? onChanged;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.fromLTRB(20, 12, 20, 4),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Expanded(child: Text(title, style: context.text.bodyLarge)),
            const SizedBox(width: 12),
            Text(format(value), style: context.text.labelLarge!.copyWith(fontFeatures: figures)),
          ],
        ),
        if (detail != null) Text(detail!, style: context.text.bodyMedium),
        Slider(
          padding: const EdgeInsets.symmetric(vertical: 14, horizontal: 4),
          value: value.clamp(min, max),
          min: min,
          max: max,
          divisions: divisions,
          semanticFormatterCallback: format,
          onChanged: onChanged,
        ),
      ],
    ),
  );
}

/// A name and a measured value.
class ValueRow extends StatelessWidget {
  const ValueRow(this.name, this.value, {super.key, this.warning = false});

  final String name;
  final String value;
  final bool warning;

  @override
  Widget build(BuildContext context) => MergeSemantics(
    child: Padding(
      padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 12),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(child: Text(name, style: context.text.bodyLarge)),
          const SizedBox(width: 16),
          Expanded(
            child: Text(
              value,
              textAlign: TextAlign.end,
              style: context.text.labelLarge!.copyWith(fontFeatures: figures, color: warning ? context.sound.noise : null),
            ),
          ),
        ],
      ),
    ),
  );
}

/// Scrolling body with a large title, shared by all pages but the first.
class PageBody extends StatelessWidget {
  const PageBody({super.key, required this.title, this.intro, required this.children});

  final String title;
  final String? intro;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => SafeArea(
    bottom: false,
    child: ListView(
      padding: const EdgeInsets.only(top: 20, bottom: 24),
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(20, 0, 20, 24),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Semantics(header: true, child: Text(title, style: context.text.headlineLarge)),
              if (intro != null)
                Padding(
                  padding: const EdgeInsets.only(top: 8),
                  child: Text(intro!, style: context.text.bodyMedium),
                ),
            ],
          ),
        ),
        ...children,
      ],
    ),
  );
}
