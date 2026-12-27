part of 'workspace.dart';

extension _AccountTools on _Workspace {
  bool get editor => profile?['scopes']?.contains('metadata') == true;
  List get stores =>
      widget.catalog.workflows(widget.tr).map((item) => item['store']).toList();
  Widget action(String label, Future<void> Function() fn) =>
      TextButton(onPressed: loading ? null : () => run(fn), child: Text(label));
  Future<String?> choose(String title, Map<String, String> options) async {
    if (!mounted) return null;
    if (options.isEmpty) {
      throw FormatException(t('No matching items.', 'Uygun kayıt yok.'));
    }
    return showDialog<String>(
      context: context,
      builder: (ctx) => SimpleDialog(
        title: Text(title),
        children: [
          for (final item in options.entries)
            SimpleDialogOption(
              onPressed: () => Navigator.pop(ctx, item.key),
              child: Text(item.value),
            ),
        ],
      ),
    );
  }

  Future<void> change(
    String path,
    Json body, {
    String method = 'POST',
    int? revision,
    String? key,
  }) async {
    await call(path, body: body, method: method, revision: revision, key: key);
    await refresh();
  }

  Future<void> accountStart(String mode) async {
    final register = mode == 'register';
    final type = register
        ? await choose(t('Account type', 'Hesap türü'), {
            'individual': t('Individual', 'Bireysel'),
            'company': t('Company', 'Şirket'),
          })
        : 'individual';
    if (!mounted || type == null) return;
    final form = await edit(
      context,
      register
          ? t('Create account', 'Hesap oluştur')
          : t('Sign in', 'Oturum aç'),
      [
        t('Email', 'E-posta'),
        if (register) t('Full name', 'Ad soyad'),
        if (type == 'company') t('Legal company name', 'Şirket unvanı'),
      ],
      help: t(
        'Continue with your identity provider to verify email, password and authenticator.',
        'E-posta, parola ve doğrulama kodu işlemleri kimlik sağlayıcınızda devam eder.',
      ),
      button: t('Continue', 'Devam'),
    );
    if (form == null) return;
    if (form.any((v) => v.isEmpty) || !form.first.contains('@')) {
      throw const FormatException('Check your email and account details.');
    }
    postForm('/auth/start', {
      'action': mode,
      'email': form.first,
      if (register) ...{'accountType': type, 'fullName': form[1]},
      if (type == 'company') 'company': form.last,
      'continue': Uri.base.path == '/mobile/connect'
          ? '/mobile/connect'
          : '/workspace',
    });
  }

  Future<void> projectEditor([Json? p]) async {
    final result = await edit(
      context,
      t('Project settings', 'Proje ayarları'),
      [
        t('Name', 'Ad'),
        'Android package',
        'Bundle ID',
        t('Default locale', 'Varsayılan dil'),
      ],
      initial: [
        p?['name'] ?? '',
        p?['android'] ?? '',
        p?['ios'] ?? '',
        p?['locale'] ?? 'en-US',
      ],
    );
    if (result == null) return;
    await change(
      p == null ? '/projects' : '/projects/${p['id']}',
      {
        'name': result[0],
        'android': result[1],
        'ios': result[2],
        'locale': result[3],
      },
      revision: p?['revision'],
      method: p == null ? 'POST' : 'PATCH',
    );
  }

  Future<void> editListing(Json p, {String? store}) async {
    final locale = await choose(t('Listing language', 'Mağaza dili'), {
      for (final l in p['locales']) l: l,
      if (store == null) '+': t('Add locale', 'Dil ekle'),
    });
    if (locale == null || !mounted) return;
    final fields = store == null
        ? p['listing'][locale]
        : p['overrides']?['$store/$locale'];
    const names = [
      'title',
      'summary',
      'description',
      'subtitle',
      'keywords',
      'notes',
      'support',
      'privacy',
    ];
    final result = await edit(
      context,
      store ?? t('Shared listing', 'Ortak mağaza metni'),
      [if (locale == '+') 'Locale', ...names],
      initial: [if (locale == '+') '', for (final k in names) fields?[k] ?? ''],
      help: store == null
          ? null
          : t(
              'Leave blank to inherit the shared value.',
              'Ortak değeri kullanmak için boş bırakın.',
            ),
    );
    if (result == null) return;
    final lang = locale == '+' ? result.removeAt(0) : locale;
    await change(
      '/projects/${p['id']}/listing',
      {
        'locale': lang,
        'store': ?store,
        if (store == null)
          'fields': Map.fromIterables(names, result)
        else
          'overrides': {
            for (final (i, v) in result.indexed)
              if (v.isNotEmpty) names[i]: v,
          },
      },
      method: 'PUT',
      revision: p['revision'],
    );
  }

  Future<void> accountStore(Json s) async {
    final values = await edit(
      context,
      s['name'],
      [t('Account label', 'Hesap adı')],
      help: t(
        'Use a label only. Configure access tokens on the server.',
        'Yalnızca hesap adını yazın. Erişim anahtarlarını sunucuda yapılandırın.',
      ),
    );
    if (values != null) {
      await change('/connections', {'store': s['id'], 'label': values.first});
    }
  }

  Future<void> importStore(String store) async {
    final file = await openFile(
      acceptedTypeGroups: [
        const XTypeGroup(label: 'Inventory', extensions: ['json']),
      ],
    );
    if (file == null) return;
    if (await file.length() > 4194304) {
      throw const FormatException('Maximum 4 MB');
    }
    final raw = jsonDecode(await file.readAsString());
    final items = raw is List ? raw : raw['apps'];
    if (!mounted) return;
    final ok = await edit(
      context,
      t('Replace inventory', 'Envanteri değiştir'),
      [],
      help: '$store · ${items.length}',
      button: t('Import', 'İçe aktar'),
    );
    if (ok != null) {
      await change('/inventory/$store', {'apps': items}, method: 'PUT');
    }
  }

  Future<void> link(String store, Json app) async {
    final values = await edit(
      context,
      app['name'],
      [if (app['identifier'] == '') 'Package name'],
      help: '$store · ${app['id']}',
      button: t('Link project', 'Projeye bağla'),
    );
    if (values != null) {
      await change('/inventory/project', {
        'store': store,
        'id': app['id'],
        'identifier': values.firstOrNull ?? '',
      });
    }
  }

  Widget inventoryPanel(Json s) {
    final store = s['id'];
    final snapshot = details['inventory']?[store];
    final conn = (details['connections'] as List? ?? [])
        .where((c) => c['store'] == store)
        .firstOrNull;
    return ExpansionTile(
      title: Text(s['name']),
      subtitle: Text(
        [
          conn?['label'],
          snapshot?['source'],
          snapshot?['updatedAt'],
        ].whereType<String>().join(' · '),
      ),
      children: [
        Wrap(
          children: [
            action(
              t('Official console', 'Resmî konsol'),
              () => browse(s['console']),
            ),
            if (admin)
              action(
                t('Connect account', 'Hesap bağla'),
                () => accountStore(s),
              ),
            if (admin && conn != null) ...[
              action(
                t('Import JSON', 'JSON içe aktar'),
                () => importStore(store),
              ),
              if (profile!['demo'] == false && stores.take(3).contains(s))
                action(
                  t('Refresh from API', 'API üzerinden yenile'),
                  () => change('/inventory/$store/refresh', {}),
                ),
            ],
          ],
        ),
        for (final a in snapshot?['apps'] ?? [])
          ListTile(
            title: Text(a['name']),
            subtitle: Text(
              "${a['identifier']} · ${a['state']}\n${a['channels'] ?? ''}",
            ),
            trailing: editor
                ? action(t('Link', 'Bağla'), () => link(store, a))
                : null,
          ),
      ],
    );
  }

  Future<void> credential(Json provider) async {
    final control = TextEditingController();
    final value = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(provider['name']),
        content: TextField(
          controller: control,
          obscureText: true,
          autocorrect: false,
          enableSuggestions: false,
          decoration: const InputDecoration(labelText: 'API key'),
        ),
        actions: [
          FilledButton(
            onPressed: () => Navigator.pop(ctx, control.text),
            child: Text(t('Save encrypted', 'Şifreli kaydet')),
          ),
        ],
      ),
    );
    control.clear();
    if (value != null) {
      await change('/ai/${provider['id']}', {'apiKey': value}, method: 'PUT');
    }
  }

  Future<void> subscribe() async {
    final prices = billing['prices'] as List;
    final options = <String, String>{};
    for (final row in prices) {
      for (final plan in ['solo', 'team']) {
        for (final period in ['month', 'year']) {
          final code = '$plan.$period.${row['currency']}';
          if (billing['available'].contains(code)) {
            final amount =
                row['$plan${period == 'month' ? 'Month' : 'Year'}'] / 100;
            options[code] = '$plan · $amount ${row['currency']} / $period';
          }
        }
      }
    }
    final sku = await choose(
      t('Select a subscription', 'Abonelik seçin'),
      options,
    );
    if (sku == null || !mounted) return;
    final parts = sku.split('.');
    final ok = await edit(
      context,
      'Stripe',
      [],
      help: options[sku],
      button: t('Continue to checkout', 'Ödeme sayfasına git'),
    );
    if (ok == null) return;
    await browse(
      (await call(
        '/billing/checkout',
        method: 'POST',
        body: {'plan': parts[0], 'cadence': parts[1], 'currency': parts[2]},
      ))['url'],
    );
  }

  List<Widget> workspaceTools() => [
    ExpansionTile(
      title: Text(t('Workspace and devices', 'Çalışma alanı ve cihazlar')),
      children: [
        if (session['email'] != null)
          SelectableText(
            [
              session['email'],
              session['profile']?['company'],
            ].whereType<String>().join(' · '),
          ),
        action(t('New workspace', 'Yeni çalışma alanı'), () async {
          final v = await edit(
            context,
            t('New workspace', 'Yeni çalışma alanı'),
            [t('Name', 'Ad')],
          );
          if (v != null) {
            final space = await call(
              '/api/console/workspaces',
              method: 'POST',
              body: {'name': v.first},
            );
            org = space['slug'];
            await refresh();
          }
        }),
        for (final row in details['members'] ?? [])
          ListTile(title: Text(row['name']), subtitle: Text(row['role'])),
        for (final device in devices)
          ListTile(
            title: Text(device['name']),
            subtitle: Text(device['expiresAt']),
            trailing: action(
              t('Revoke', 'İptal et'),
              () => change(
                '/api/mobile/v1/workspaces/${profile!['workspaceId']}/devices/${device['id']}',
                {},
                method: 'DELETE',
              ),
            ),
          ),
        for (final row in details['audit'] ?? [])
          ListTile(
            title: Text(row['action'] ?? row['event'] ?? ''),
            subtitle: Text("${row['actor'] ?? ''} · ${row['at'] ?? ''}"),
          ),
      ],
    ),
    ExpansionTile(
      title: Text(t('Store inventory', 'Mağaza envanteri')),
      children: [for (final s in stores) inventoryPanel(s)],
    ),
    ExpansionTile(
      title: Text(t('AI providers', 'Yapay zekâ sağlayıcıları')),
      children: [
        if (studio['configured'] != true)
          Text(
            profile!['demo'] == true
                ? t(
                    'Demo · Local examples only',
                    'Demo · Yalnızca yerel örnekler',
                  )
                : t(
                    'Key storage unavailable',
                    'Anahtar depolama yapılandırılmadı',
                  ),
          ),
        for (final p in studio['providers'] ?? [])
          ListTile(
            title: Text(p['name']),
            subtitle: Text(p['model']),
            trailing: p['connected'] == true
                ? action(
                    t('Disconnect', 'Bağlantıyı kes'),
                    () => change('/ai/${p['id']}', {}, method: 'DELETE'),
                  )
                : studio['configured'] == true
                ? action(t('Connect', 'Bağla'), () => credential(p))
                : null,
          ),
      ],
    ),
    ExpansionTile(
      title: Text(t('Subscription', 'Abonelik')),
      subtitle: Text(
        "${billing['plan'] ?? 'free'} · ${billing['status'] ?? ''}",
      ),
      children: [
        if (billing['checkout'] == true && profile!['role'] == 'OWNER') ...[
          if (billing['testMode'] == true) const Text('Stripe · TEST'),
          action(t('Choose plan', 'Plan seç'), subscribe),
          if (billing['portal'] == true)
            action(
              t('Manage subscription', 'Aboneliği yönet'),
              () async => browse(
                (await call(
                  '/billing/portal',
                  method: 'POST',
                  body: {},
                ))['url'],
              ),
            ),
        ] else
          Text(t('Checkout unavailable', 'Ödeme kullanılamıyor')),
      ],
    ),
  ];

  Future<void> studioAction(Json p, bool review) async {
    final projectFiles = files.where(
      (f) =>
          f['projectId'] == p['id'] &&
          f['inspection'] == 'IMAGE_VERIFIED' &&
          (review || f['screenshot'] == null),
    );
    final source = await choose(t('Capture', 'Ekran görüntüsü'), {
      for (final file in projectFiles) file['id']: file['name'],
    });
    if (source == null) return;
    final slot = await choose(t('Target device', 'Hedef cihaz'), {
      for (final s in media['slots'])
        if (review || s['rawOnly'] != true)
          s['id']: "${s['store']} · ${s['name']}",
    });
    if (slot == null) return;
    final base = '/projects/${p['id']}/screenshot-';
    if (review) {
      final locale = await choose('Locale', {
        for (final l in p['locales']) l: l,
      });
      if (locale == null || !mounted) return;
      final url = Uri.base.resolve(
        '/api/console/workspaces/$org/files/$source/content',
      );
      final res = await http.get(url);
      if (!mounted || res.statusCode != 200) return;
      final ok = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          scrollable: true,
          title: Text(slot),
          content: Image.memory(res.bodyBytes, height: 360),
          actions: [
            FilledButton(
              onPressed: () => Navigator.pop(ctx, true),
              child: Text(
                t('Confirm accurate capture', 'Görüntünün doğruluğunu onayla'),
              ),
            ),
          ],
        ),
      );
      if (ok == true) {
        await change('${base}review', {
          'locale': locale,
          'confirmedCapture': true,
          'revision': p['revision'],
          'assetId': source,
          'slotId': slot,
        });
      }
      return;
    }
    final dims = await choose(t('Output size', 'Çıktı boyutu'), {
      for (final d in media['slots'].firstWhere(
        (s) => s['id'] == slot,
      )['presets'])
        d.join('x'): d.join(' × '),
    });
    if (dims == null) return;
    final provider = await choose(t('Image provider', 'Görsel sağlayıcısı'), {
      for (final v in studio['providers'])
        if (v['image'] == true &&
            (v['connected'] == true || studio['demo'] == true))
          v['id']: v['name'],
    });
    if (provider == null || !mounted) return;
    final prompt = await edit(
      context,
      t('Background', 'Arka plan'),
      ['Prompt'],
      complete: false,
      checkboxLabel: t(
        'Refine prompt with Claude',
        'İstemi Claude ile iyileştir',
      ),
      help: t(
        'Only the prompt goes to the provider.',
        'Sağlayıcıya sadece istem gider.',
      ),
    );
    if (prompt == null) return;
    var text = prompt.first;
    if (prompt.last == 'true') {
      text = (await call(
        '/ai/claude/refine',
        method: 'POST',
        body: {'prompt': text},
      ))['prompt'];
    }
    if (!mounted) return;
    final ok = await edit(
      context,
      studio['demo'] == true ? 'Demo' : provider,
      ['Prompt'],
      initial: [text],
      button: t('Generate draft', 'Taslak üret'),
    );
    if (ok == null) return;
    await change('${base}drafts', {
      'width': int.parse(dims.split('x').first),
      'height': int.parse(dims.split('x').last),
      'slotId': slot,
      'sourceId': source,
      'provider': provider,
      'prompt': ok.first,
    }, key: const Uuid().v4());
  }

  Future<void> assetAssignment(Json p) async {
    final asset = await choose(t('Media file', 'Görsel'), {
      for (final f in files)
        if (f['projectId'] == p['id'] &&
            f['kind'] == 'asset' &&
            f['screenshot'] == null)
          f['id']: f['name'],
    });
    if (asset == null) return;
    final locale = await choose('Locale', {for (final l in p['locales']) l: l});
    if (locale == null) return;
    final store = await choose(t('Store', 'Mağaza'), {
      '': t('All stores', 'Tüm mağazalar'),
      for (final s in stores) s['id']: s['name'],
    });
    if (store == null) return;
    final slot = await choose(t('Placement', 'Yerleşim'), {
      'PHONE_SCREENSHOT': t('Phone', 'Telefon'),
      'TABLET_SCREENSHOT': 'Tablet',
      'APP_ICON': t('App icon', 'Simge'),
      'FEATURE_GRAPHIC': t('Feature graphic', 'Tanıtım görseli'),
    });
    if (slot == null || !mounted) return;
    final position = await edit(
      context,
      t('Assign image', 'Görseli ata'),
      [t('Order', 'Sıra')],
      initial: ['0'],
    );
    if (position == null) return;
    await change(
      '/projects/${p['id']}/assignments',
      {
        'assetId': asset,
        'store': store,
        'locale': locale,
        'slot': slot,
        'order': int.parse(position.first),
      },
      method: 'PUT',
      revision: p['revision'],
    );
  }

  List<Widget> projectTools(Json p) => [
    Wrap(
      children: [
        if (editor) ...[
          action(t('Edit project', 'Projeyi düzenle'), () => projectEditor(p)),
          action(t('Manage listing', 'Mağaza metni'), () => editListing(p)),
          action(t('Store overrides', 'Mağazaya özel metin'), () async {
            final store = await choose(t('Store', 'Mağaza'), {
              for (final s in stores) s['id']: s['name'],
            });
            if (store != null) await editListing(p, store: store);
          }),
          action(t('Map store ID', 'Mağaza kimliğini bağla'), () async {
            final store = await choose(t('Store', 'Mağaza'), {
              for (final s in stores) s['id']: s['name'],
            });
            if (store == null || !mounted) return;
            final v = await edit(
              context,
              store,
              ['App ID'],
              initial: [p['storeApps'][store] ?? ''],
            );
            if (v != null) {
              await change('/projects/${p['id']}/store-apps', {
                'store': store,
                'appId': v.first,
              }, revision: p['revision']);
            }
          }),
          action(t('Assign image', 'Görseli ata'), () => assetAssignment(p)),
          if (p['locales'].length > 1)
            action(t('Remove translation', 'Çeviriyi kaldır'), () async {
              final l = await choose('Locale', {
                for (final l in p['locales'])
                  if (l != p['locale']) l: l,
              });
              if (l == null || !mounted) return;
              if (await edit(
                    context,
                    t(
                      'Remove translation and assignments?',
                      'Çeviri ve atamalar kaldırılsın mı?',
                    ),
                    [],
                    help: l,
                    button: t('Remove', 'Kaldır'),
                  ) !=
                  null) {
                await change(
                  '/projects/${p['id']}/listing',
                  {'locale': l, 'remove': true},
                  method: 'PUT',
                  revision: p['revision'],
                );
              }
            }),
          action(t('Publishing dashboard', 'Yayın kontrol listesi'), () async {
            await widget.openPlanner(
              context,
              {
                ...p,
                'plan': details['planners']?[p['id']] ?? {},
                'demo': profile!['demo'],
              },
              (data) async => await call(
                '/projects/${p['id']}/planner',
                method: 'PUT',
                body: data,
              ),
            );
            await refresh();
          }),
          action(
            t('Compose screenshot', 'Ekran görüntüsü oluştur'),
            () => studioAction(p, false),
          ),
          action(
            t('Review screenshots', 'Görüntüleri incele'),
            () => studioAction(p, true),
          ),
        ],
        if (admin &&
            profile!['demo'] == false &&
            p['storeApps']['GOOGLE_PLAY'] != null)
          action(t('Play tracks', 'Play kanalları'), () async {
            final v = await edit(context, 'Google Play', [
              'Closed track (optional)',
            ]);
            if (v != null) {
              await change('/inventory/play-tracks', {
                'projectId': p['id'],
                'closed': v.first,
              });
            }
          }),
      ],
    ),
    for (final e
        in (details['playReports']?[p['android']]?['tracks'] as Map? ?? {})
            .entries)
      ListTile(
        title: Text('${e.key} · ${e.value['state']}'),
        subtitle: Text(e.value['versionCodes'].join(', ')),
      ),
    for (final a in details['assignments'] ?? [])
      if (a['projectId'] == p['id'])
        ListTile(
          title: Text("${a['slot']} · ${a['locale']}"),
          subtitle: Text(a['assetId']),
          trailing: editor
              ? action(
                  t('Unassign', 'Atamayı kaldır'),
                  () => change(
                    '/projects/${p['id']}/assignments',
                    {...a, 'remove': true},
                    method: 'PUT',
                    revision: p['revision'],
                  ),
                )
              : null,
        ),
  ];
}
