import 'package:material_ui/material_ui.dart';
import 'package:url_launcher/url_launcher.dart';

Future<void> browse(String address) async {
  await launchUrl(Uri.parse(address), mode: LaunchMode.externalApplication);
}

Future<List<String>?> edit(
  BuildContext context,
  String title,
  List<String> labels, {
  List initial = const [],
  String? help,
  String button = 'Save',
  List choices = const [],
  bool? complete,
  String? checkboxLabel,
}) async {
  final values = List.generate(
    labels.length,
    (i) => i < initial.length ? initial[i].toString() : '',
  );
  var checked = complete ?? false;
  return showDialog<List<String>>(
    context: context,
    builder: (ctx) => StatefulBuilder(
      builder: (ctx, set) => AlertDialog(
        title: Text(title),
        scrollable: true,
        content: SizedBox(
          width: 460,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              if (help != null) Text(help),
              for (final (i, label) in labels.indexed)
                Padding(
                  padding: const EdgeInsets.only(top: 16),
                  child: choices.isNotEmpty && i == 0
                      ? DropdownButtonFormField<String>(
                          decoration: InputDecoration(labelText: label),
                          isExpanded: true,
                          initialValue:
                              choices.any((c) => c['first'] == values[i])
                              ? values[i]
                              : null,
                          items: [
                            for (final c in choices)
                              DropdownMenuItem(
                                value: c['first'] as String,
                                child: Text(
                                  c['second'],
                                  overflow: TextOverflow.ellipsis,
                                ),
                              ),
                          ],
                          onChanged: (v) => values[i] = v ?? '',
                        )
                      : TextFormField(
                          initialValue: values[i],
                          decoration: InputDecoration(labelText: label),
                          maxLength: 4000,
                          minLines: 1,
                          maxLines: 6,
                          onChanged: (v) => values[i] = v,
                        ),
                ),
              if (complete != null)
                CheckboxListTile(
                  contentPadding: EdgeInsets.zero,
                  value: checked,
                  onChanged: (v) => set(() => checked = v!),
                  title: Text(
                    checkboxLabel ??
                        (Localizations.localeOf(ctx).languageCode == 'tr'
                            ? 'Tamamlandı'
                            : 'Complete'),
                  ),
                ),
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: Text(MaterialLocalizations.of(ctx).cancelButtonLabel),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, [
              ...values.map((s) => s.trim()),
              if (complete != null) checked.toString(),
            ]),
            child: Text(button),
          ),
        ],
      ),
    ),
  );
}
