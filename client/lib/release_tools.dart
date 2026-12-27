part of 'workspace.dart';

extension _ReleaseTools on _Workspace {
  Future<void> releaseEditor(Json p, [Json? previous]) async {
    final selected = <String, Json>{
      for (final target in previous?['targets'] ?? [])
        target['store']: Map<String, dynamic>.from(target),
    };
    final items = files.where(
      (item) => item['projectId'] == p['id'] && item['kind'] == 'build',
    );
    final accepted = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, set) => AlertDialog(
          title: Text(t('Release targets', 'Sürüm hedefleri')),
          scrollable: true,
          content: SizedBox(
            width: 520,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                for (final s in stores)
                  Builder(
                    builder: (context) {
                      final store = s['id'];
                      final matches = items
                          .where(
                            (item) => widget.catalog
                                .formats(store)
                                .contains(item['format']),
                          )
                          .toList();
                      final tracks = switch (store) {
                        'GOOGLE_PLAY' => [
                          'internal',
                          'open',
                          'closed',
                          'production',
                        ],
                        'APPLE_APP_STORE' => [
                          'internal',
                          'external',
                          'production',
                        ],
                        _ => ['beta', 'production'],
                      };
                      final target = selected[store];
                      return Column(
                        children: [
                          CheckboxListTile(
                            value: target != null,
                            title: Text(s['name']),
                            subtitle: matches.isEmpty
                                ? Text(
                                    t(
                                      'Upload a matching build first',
                                      'Önce uyumlu bir paket yükleyin',
                                    ),
                                  )
                                : null,
                            onChanged: matches.isEmpty && target == null
                                ? null
                                : (v) => set(() {
                                    if (v == true) {
                                      selected[store] = {
                                        'store': store,
                                        'buildId': matches.first['id'],
                                        'track': tracks.first,
                                      };
                                    } else {
                                      selected.remove(store);
                                    }
                                  }),
                          ),
                          if (target != null) ...[
                            DropdownButton<String>(
                              isExpanded: true,
                              value:
                                  matches.any(
                                    (m) => m['id'] == target['buildId'],
                                  )
                                  ? target['buildId']
                                  : null,
                              items: [
                                for (final build in matches)
                                  DropdownMenuItem(
                                    value: build['id'] as String,
                                    child: Text(build['name']),
                                  ),
                              ],
                              onChanged: (v) =>
                                  set(() => target['buildId'] = v),
                            ),
                            DropdownButton<String>(
                              isExpanded: true,
                              value: target['track'] ?? 'review',
                              items: [
                                for (final track in ['review', ...tracks])
                                  DropdownMenuItem(
                                    value: track,
                                    child: Text(track),
                                  ),
                              ],
                              onChanged: (v) => set(() => target['track'] = v),
                            ),
                          ],
                        ],
                      );
                    },
                  ),
              ],
            ),
          ),
          actions: [
            FilledButton(
              onPressed: selected.isEmpty
                  ? null
                  : () => Navigator.pop(ctx, true),
              child: Text(t('Continue', 'Devam')),
            ),
          ],
        ),
      ),
    );
    if (!mounted || accepted != true) return;
    final values = await edit(
      context,
      t('Release draft', 'Sürüm taslağı'),
      [t('Version', 'Sürüm'), t('Notes', 'Notlar'), 'Git commit'],
      initial: [
        previous?['version'] ?? '',
        previous?['notes'] ?? '',
        previous?['sourceCommit'] ?? '',
      ],
    );
    if (values == null) return;
    await change(
      previous == null
          ? '/projects/${p['id']}/releases'
          : '/releases/${previous['id']}',
      {
        'version': values.first,
        'notes': values[1],
        'sourceCommit': values[2],
        'targets': [
          for (final v in selected.values)
            {
              for (final k in ['store', 'track', 'buildId']) k: v[k],
            },
        ],
      },
      method: previous == null ? 'POST' : 'PATCH',
      revision: previous?['revision'],
    );
  }

  Future<void> submitPlan(Json r) async {
    final plan = r['approvedPlan'];
    final ids = <String>{for (final v in plan['targets']) v['id']};
    var acknowledge = false;
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, set) => AlertDialog(
          title: Text(
            t('Simulate approved release', 'Onaylı sürümü simüle et'),
          ),
          scrollable: true,
          content: SizedBox(
            width: 420,
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  "${r['version']} · ${plan['approvingName']}\n${plan['expiresAt']}",
                ),
                Text(
                  t(
                    'Demo only. Nothing is sent to a store.',
                    'Yalnızca demo. Mağazaya gönderim yapılmaz.',
                  ),
                ),
                for (final target in plan['targets'])
                  CheckboxListTile(
                    value: ids.contains(target['id']),
                    title: Text(target['store']),
                    onChanged: (v) => set(() {
                      acknowledge = false;
                      if (v == true) {
                        ids.add(target['id']);
                      } else {
                        ids.remove(target['id']);
                      }
                    }),
                  ),
                if (ids.length < r['targets'].length)
                  CheckboxListTile(
                    value: acknowledge,
                    title: Text(
                      t(
                        'I accept the excluded targets',
                        'Hariç tutulan hedefleri kabul ediyorum',
                      ),
                    ),
                    onChanged: (v) => set(() => acknowledge = v!),
                  ),
              ],
            ),
          ),
          actions: [
            FilledButton(
              onPressed:
                  ids.isNotEmpty &&
                      (ids.length == r['targets'].length || acknowledge)
                  ? () => Navigator.pop(ctx, true)
                  : null,
              child: Text(t('Queue simulation', 'Simülasyonu sıraya al')),
            ),
          ],
        ),
      ),
    );
    if (ok != true) return;
    await change("/releases/${r['id']}/${kIsWeb ? 'deploy' : 'submit'}", {
      'planId': plan['id'],
      'planHash': plan['hash'],
      'targetIds': ids.toList(),
      (kIsWeb ? 'partial' : 'acknowledgeExcluded'): acknowledge,
    }, key: const Uuid().v4());
  }

  List<Widget> releaseActions(Json r) {
    final path = "/releases/${r['id']}";
    final plan = r['plan'];
    final submit = profile!['scopes'].contains('submit');
    return [
      if (kIsWeb)
        Wrap(
          children: [
            if (editor && r['operationId'] == null) ...[
              action(
                t('Edit targets', 'Hedefleri düzenle'),
                () => releaseEditor(
                  projects.firstWhere((p) => p['id'] == r['projectId']),
                  r,
                ),
              ),
              action(
                t('Run preflight', 'Ön kontrol'),
                () => change('$path/preflight', {}),
              ),
            ],
            if (submit &&
                plan != null &&
                plan['approval'] == null &&
                r['operationId'] == null)
              action(t('Approve plan', 'Planı onayla'), () async {
                final names = r['targets']
                    .where((v) => v['state'] == 'READY_FOR_APPROVAL')
                    .map((v) => v['store'])
                    .join(', ');
                final ok = await edit(
                  context,
                  t('Approve plan', 'Planı onayla'),
                  [],
                  help: "${r['version']} · $names\n${plan['hash']}",
                  button: t('Approve', 'Onayla'),
                );
                if (ok != null) {
                  await change("$path/plans/${plan['id']}/approve", {
                    'planHash': plan['hash'],
                  });
                }
              }),
            action(
              t('Release report', 'Sürüm raporu'),
              () => browse(
                Uri.base
                    .resolve('/api/console/workspaces/$org$path/report')
                    .toString(),
              ),
            ),
          ],
        ),
      if (plan != null)
        for (final target in plan['targets'])
          ExpansionTile(
            title: Text("${target['store']} · ${target['track']}"),
            subtitle: Text(
              [
                target['build'],
                ...target['issues'],
                ...target['manual'],
              ].join(' · '),
            ),
            children: [
              for (final entry in target['diff'])
                ListTile(
                  title: Text(
                    "${entry['locale']} · ${entry['field']} · ${entry['source']}",
                  ),
                  subtitle: Text(entry['value'] ?? ''),
                ),
            ],
          ),
      if (submit && r['approvedPlan'] != null && profile!['demo'] == true)
        action(
          t('Simulate submission', 'Gönderimi simüle et'),
          () => submitPlan(r),
        ),
      for (final target in r['targets'])
        ListTile(
          title: Text(target['store']),
          subtitle: Text("${target['state']} · ${target['note'] ?? ''}"),
          trailing: !kIsWeb || !submit
              ? null
              : switch (target['state']) {
                  'RETRY_WAIT' => action(
                    t('Retry', 'Yeniden dene'),
                    () => change("$path/targets/${target['id']}/retry", {}),
                  ),
                  'QUEUED' => action(
                    t('Cancel', 'İptal'),
                    () => change("$path/targets/${target['id']}/cancel", {}),
                  ),
                  'BLOCKED' || 'MANUAL_ACTION_REQUIRED' => action(
                    t('Note', 'Not'),
                    () async {
                      final v = await edit(context, target['store'], ['Note']);
                      if (v != null) {
                        await change("$path/targets/${target['id']}/manual", {
                          'note': v.first,
                        });
                      }
                    },
                  ),
                  _ => null,
                },
        ),
    ];
  }
}
