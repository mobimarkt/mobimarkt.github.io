import 'dart:convert';

import 'package:file_selector/file_selector.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import 'package:material_ui/material_ui.dart';
import 'package:uuid/uuid.dart';

import 'plan.dart';
import 'forms.dart';
import 'workspace.dart';
import 'storage.dart' if (dart.library.js_interop) 'storage_web.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  final catalog = Catalog(
    jsonDecode(await rootBundle.loadString('assets/catalog.json')),
  );
  String? raw;
  Library? library;
  try {
    raw = await readPlans();
    library = Library.load(raw);
  } catch (_) {}
  runApp(Mobimarkt(catalog, library, raw));
}

class Mobimarkt extends StatefulWidget {
  final Catalog catalog;
  final Library? library;
  final String? raw;
  final Future<Json> Function(Json)? remote;
  final VoidCallback? exit;
  const Mobimarkt(
    this.catalog,
    this.library,
    this.raw, {
    super.key,
    this.remote,
    this.exit,
  });
  @override
  State<Mobimarkt> createState() => _Console();
}

class _Console extends State<Mobimarkt> {
  final nav = GlobalKey<NavigatorState>();
  final messages = GlobalKey<ScaffoldMessengerState>();
  late bool tr = PlatformDispatcher.instance.locale.languageCode == 'tr';
  String t(String en, String turkish) => tr ? turkish : en;
  late Library lib = widget.library ?? Library.load(null);
  late String? raw = widget.raw;
  String get webPath => Uri.base.path.replaceFirst(RegExp(r'/+$'), '');
  late int page = kIsWeb
      ? (Uri.base.fragment == 'apps'
            ? 1
            : webPath == '/mobile/connect' ||
                  [
                    '/workspace',
                    '/sign-in',
                    '/register',
                    '/demo',
                  ].contains(webPath) ||
                  webPath.startsWith('/w/')
            ? 3
            : 0)
      : 3;
  int storeIndex = 0, version = 0;
  bool busy = false;
  String query = '', format = '', status = '';
  final filter = <String>{};
  Catalog get catalog => widget.catalog;
  List<Json> get stores => catalog.workflows(tr).toList();
  Json get flow => stores[storeIndex];
  Json get store => flow['store'];
  String get sid => store['id'];
  List get setup => [
    if (flow['registration'] != null)
      {
        'title': t('Registration', 'Kayıt'),
        'steps': [flow['registration']],
      },
    ...flow['setup'],
  ];
  BuildContext get ctx => nav.currentContext!;
  void error(Object e) =>
      messages.currentState?.showSnackBar(SnackBar(content: Text('$e')));
  Future<void> save(void Function(Library) change, {int? next}) async {
    if (busy) return;
    if (widget.library == null) {
      error(
        t(
          'Storage unavailable. Reload before editing.',
          'Kayıt okunamadı. Düzenlemeden önce yenileyin.',
        ),
      );
      return;
    }
    setState(() => busy = true);
    try {
      final copy = Library.load(jsonEncode(lib.data));
      change(copy);
      final value = jsonEncode(copy.data);
      if (widget.remote == null) {
        await writePlans(raw, value);
      } else {
        copy.app['plan'] = await widget.remote!(copy.plan);
      }
      if (mounted) {
        setState(() {
          raw = value;
          lib = copy;
          if (next != null) {
            page = next;
            version = 0;
          }
        });
      }
    } catch (e) {
      error(e);
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> add() async {
    final fields = await edit(ctx, t('Add app', 'Uygulama ekle'), [
      t('App name', 'Uygulama adı'),
      'Android package',
      'Bundle ID',
    ], button: t('Create', 'Oluştur'));
    if (fields == null) return;
    if (fields.first.isEmpty) {
      error(t('Enter a name', 'Ad girin'));
      return;
    }
    final id = const Uuid().v4();
    await save((l) {
      l.apps.add(
        newApp(id, fields[0], fields[1], fields[2], [
          for (final f in stores)
            if (matches(f)) f['store']['id'],
        ]),
      );
      l.data['active'] = id;
    }, next: 2);
  }

  bool matches(Json f) =>
      (filter.isEmpty || filter.contains(f['store']['id'])) &&
      (format.isEmpty || catalog.formats(f['store']['id']).contains(format));
  Future<void> chooseFile() async {
    try {
      final file = await openFile(
        acceptedTypeGroups: [
          const XTypeGroup(
            label: 'Android / iOS',
            extensions: ['aab', 'apk', 'ipa'],
          ),
        ],
      );
      if (file == null) return;
      final ext = file.name.split('.').last.toUpperCase();
      if (!['APK', 'AAB', 'IPA'].contains(ext)) {
        throw const FormatException('APK, AAB, IPA');
      }
      setState(() {
        format = ext;
        filter.clear();
      });
    } catch (e) {
      error(e);
    }
  }

  Widget title(String text) => Text(
    text,
    style: const TextStyle(
      fontSize: 26,
      fontWeight: FontWeight.w700,
      letterSpacing: -.7,
    ),
  );
  Widget panel(List<Widget> children) => Card(
    margin: const EdgeInsets.symmetric(vertical: 8),
    elevation: 0,
    color: Colors.white,
    shape: RoundedRectangleBorder(
      side: const BorderSide(color: Color(0xffdce3eb)),
      borderRadius: BorderRadius.circular(18),
    ),
    child: Padding(
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        spacing: 12,
        children: children,
      ),
    ),
  );
  late String section = kIsWeb ? webPath : '/';
  String? currency;
  Map<String, String> get sections => {
    '/about': t('Workflow', 'İş akışı'),
    '/pricing': t('Pricing', 'Fiyatlar'),
    '/mobile': t('Mobile', 'Mobil'),
    '/docs': t('Documentation', 'Belgeler'),
    '/status': t('Store readiness', 'Mağaza hazırlığı'),
  };
  Widget guide() => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      panel([
        title(sections[section]!),
        if (section == '/pricing') ...[
          DropdownButton<String>(
            value: currency ?? (tr ? 'TRY' : 'USD'),
            items: [
              for (final p in catalog.prices)
                DropdownMenuItem<String>(
                  value: p['currency'],
                  child: Text(p['currency']),
                ),
            ],
            onChanged: (v) => setState(() => currency = v),
          ),
          for (final p in catalog.prices)
            if (p['currency'] == (currency ?? (tr ? 'TRY' : 'USD')))
              for (final plan in ['solo', 'team'])
                ListTile(
                  title: Text(plan == 'solo' ? 'Solo' : 'Team'),
                  subtitle: Text(
                    "${p['currency']} ${p['${plan}Month'] / 100} / ${t('month', 'ay')} · ${p['${plan}Year'] / 100} / ${t('year', 'yıl')}",
                  ),
                ),
        ] else if (section == '/mobile') ...[
          Text(
            t(
              'Open Mobimarkt on your phone and enter your private console URL. Select Pair device here and enter the code shown on your phone.',
              'Telefonunuzda Mobimarkt’u açıp özel panel adresinizi girin. Burada Cihaz eşleştir seçeneğine dokunup telefonda görünen kodu girin.',
            ),
          ),
          Text(
            t(
              'Review listings and submit approved targets. Approval takes place in the web console.',
              'Mağaza bilgilerini inceleyin ve onaylı hedefleri gönderin. Onay web panelinden verilir.',
            ),
          ),
        ] else if (section != '/status') ...[
          Text(
            t(
              'Create a project or import an app from your store inventory. Add localized listing text, upload builds and choose release targets.',
              'Proje oluşturun veya mağaza envanterinden uygulama alın. Çevirileri ve paketleri ekleyip sürüm hedeflerini seçin.',
            ),
          ),
          Text(
            t(
              'Run preflight and review each change before approval. Demo submissions are simulated.',
              'Ön kontrolü çalıştırın ve onaylamadan önce değişiklikleri inceleyin. Demo gönderimleri simülasyondur.',
            ),
          ),
          title(t('Screenshot studio', 'Ekran görüntüsü stüdyosu')),
          Text(
            t(
              'Upload an app capture. Choose a device and use your own AI key to generate the surrounding artwork.',
              'Uygulamanızın ekran görüntüsünü yükleyin. Cihaz seçin ve çevresindeki tasarımı kendi yapay zekâ anahtarınızla oluşturun.',
            ),
          ),
          TextButton(
            onPressed: () => browse(
              'https://support.google.com/googleplay/android-developer/answer/9866151',
            ),
            child: Text(
              t(
                'Google Play screenshot requirements',
                'Google Play görsel gereksinimleri',
              ),
            ),
          ),
          TextButton(
            onPressed: () => browse(
              'https://developer.apple.com/help/app-store-connect/reference/app-information/screenshot-specifications/',
            ),
            child: Text(
              t(
                'Apple screenshot specifications',
                'Apple görsel gereksinimleri',
              ),
            ),
          ),
        ],
        FilledButton(
          onPressed: () => go(3),
          child: Text(t('Private workspace', 'Özel çalışma alanı')),
        ),
      ]),
      if (['/status', '/docs', '/about'].contains(section))
        panel([
          for (final f in stores)
            ListTile(
              title: Text(f['store']['name']),
              subtitle: Text(
                "${f['store']['stage']} · ${catalog.formats(f['store']['id']).join(', ')}",
              ),
              trailing: const Icon(Icons.open_in_new),
              onTap: () => browse(f['store']['console']),
            ),
        ]),
    ],
  );
  Widget welcome() => LayoutBuilder(
    builder: (context, c) {
      final price = catalog.prices.firstWhere(
        (p) => p['currency'] == (tr ? 'TRY' : 'USD'),
      );
      final intro = panel([
        title('Mobimarkt Console'),
        Text(
          t(
            'Manage your apps, store listings and releases.',
            'Uygulamalarınızı, mağaza girişlerinizi ve sürümlerinizi yönetin.',
          ),
        ),
        FilledButton.icon(
          onPressed: () => go(3),
          icon: const Icon(Icons.lock_outline),
          label: Text(t('Private workspace', 'Özel çalışma alanı')),
        ),
        OutlinedButton.icon(
          onPressed: () => go(1),
          icon: const Icon(Icons.grid_view),
          label: Text(t('Explore the console', 'Paneli keşfet')),
        ),
        Text(
          t(
            'Demo apps and local plans · No sign-in required',
            'Demo uygulamalar ve yerel planlar · Giriş gerekmez',
          ),
        ),
        ExpansionTile(
          tilePadding: EdgeInsets.zero,
          initiallyExpanded: kIsWeb && webPath == '/pricing',
          title: Text(t('Pricing', 'Fiyatlar')),
          children: [
            for (final plan in ['solo', 'team'])
              ListTile(
                title: Text(plan == 'solo' ? 'Solo' : 'Team'),
                subtitle: Text(
                  "${price['currency']} ${price['${plan}Month'] / 100} / ${t('month', 'ay')} · ${price['${plan}Year'] / 100} / ${t('year', 'yıl')}",
                ),
              ),
          ],
        ),
      ]);
      final directory = panel([
        title(t('App stores', 'Uygulama mağazaları')),
        for (final (i, f) in stores.indexed)
          ListTile(
            contentPadding: EdgeInsets.zero,
            leading: Icon(i == 1 ? Icons.apple : Icons.android),
            title: Text(f['store']['name']),
            subtitle: Text(
              [
                    t('US\$25 once', 'Tek seferlik 25 USD'),
                    t('US\$99 / year', 'Yıllık 99 USD'),
                    t('Free signup', 'Ücretsiz kayıt'),
                    t('Free signup', 'Ücretsiz kayıt'),
                  ].elementAtOrNull(i) ??
                  t('Check region', 'Bölgeye göre'),
            ),
            trailing: const Icon(Icons.open_in_new, size: 18),
            onTap: () => browse(f['store']['console']),
          ),
      ]);
      return c.maxWidth < 780
          ? Column(children: [intro, directory])
          : Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              spacing: 24,
              children: [
                Expanded(child: intro),
                Expanded(child: directory),
              ],
            );
    },
  );
  Widget inventory() => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      Wrap(
        alignment: WrapAlignment.spaceBetween,
        spacing: 12,
        runSpacing: 10,
        children: [
          title(t('All apps', 'Tüm uygulamalar')),
          FilledButton.icon(
            onPressed: add,
            icon: const Icon(Icons.add),
            label: Text(t('Add app', 'Uygulama ekle')),
          ),
        ],
      ),
      panel([
        TextField(
          decoration: InputDecoration(
            prefixIcon: const Icon(Icons.search),
            hintText: t('Search apps', 'Uygulama ara'),
          ),
          onChanged: (v) => setState(() => query = v.toLowerCase()),
        ),
        Wrap(
          spacing: 6,
          children: [
            for (final f in stores)
              FilterChip(
                label: Text(f['store']['name']),
                selected: filter.contains(f['store']['id']),
                onSelected: (v) => setState(
                  () => v
                      ? filter.add(f['store']['id'])
                      : filter.remove(f['store']['id']),
                ),
              ),
          ],
        ),
        Wrap(
          spacing: 10,
          children: [
            OutlinedButton.icon(
              onPressed: chooseFile,
              icon: const Icon(Icons.folder_open),
              label: Text(t('Check local file', 'Yerel dosyayı kontrol et')),
            ),
            if (format.isNotEmpty)
              InputChip(
                label: Text(format),
                onDeleted: () => setState(() => format = ''),
              ),
            for (final v in ['Demo', t('Local', 'Yerel')])
              ChoiceChip(
                label: Text(v),
                selected: status == v,
                onSelected: (on) => setState(() => status = on ? v : ''),
              ),
          ],
        ),
        Text(
          t(
            'Extension suggestions only. Nothing is uploaded.',
            'Yalnızca uzantıya göre öneri yapılır. Dosya yüklenmez.',
          ),
        ),
        if (format.isNotEmpty)
          Text(
            stores.where(matches).map((s) => s['store']['name']).join(' · '),
          ),
      ]),
      for (final a in lib.apps)
        if ([
              a['name'],
              a['android'],
              a['ios'],
            ].join(' ').toLowerCase().contains(query) &&
            (status.isEmpty || (status == 'Demo') == (a['demo'] == true)) &&
            stores
                .where(matches)
                .any(
                  (f) =>
                      (a['destinations'] ?? []).isEmpty ||
                      a['destinations'].contains(f['store']['id']),
                ))
          panel([
            ListTile(
              contentPadding: EdgeInsets.zero,
              leading: const CircleAvatar(child: Icon(Icons.apps)),
              title: Text(a['name']),
              subtitle: Text(
                '${a['demo'] == true ? 'Demo · ' : ''}${a['plan']['releases'].first['version']}',
              ),
              trailing: const Icon(Icons.chevron_right),
              onTap: () => save((l) => l.data['active'] = a['id'], next: 2),
            ),
          ]),
    ],
  );
  Future<void> task(Json stage, Json step, bool base) async {
    final key = base ? step['id'] : '${stage['id']}.${step['id']}';
    final answer = lib.answer(version, sid, base, key);
    final result = await edit(
      ctx,
      step['title'],
      List<String>.from(step['fields']),
      initial: answer?['fields'] ?? [],
      help: step['help'],
      complete: answer?['complete'] ?? false,
      choices: step['choices'],
      button: t('Save', 'Kaydet'),
    );
    if (result == null) return;
    final done = result.removeLast() == 'true';
    await save((l) => l.setAnswer(version, sid, base, key, result, done));
  }

  int count(Json group, bool base) => (group['steps'] as List)
      .where(
        (s) =>
            lib.answer(
              version,
              sid,
              base,
              base ? s['id'] : '${group['id']}.${s['id']}',
            )?['complete'] ==
            true,
      )
      .length;
  Widget stage(Json group, bool base) {
    final done = count(group, base);
    final total = group['steps'].length;
    final locked =
        !base &&
        group['requiresSetup'] == true &&
        setup.any((g) => count(g, true) != g['steps'].length);
    return ExpansionTile(
      key: ValueKey('$sid-$version-${group['id']}'),
      tilePadding: EdgeInsets.zero,
      title: Text(group['title']),
      subtitle: Text(
        locked
            ? t('Finish setup first', 'Önce kurulumu tamamlayın')
            : '$done / $total',
      ),
      enabled: !locked,
      children: [
        for (final s in group['steps'])
          ListTile(
            title: Text(s['title']),
            leading: Icon(
              lib.answer(
                        version,
                        sid,
                        base,
                        base ? s['id'] : '${group['id']}.${s['id']}',
                      )?['complete'] ==
                      true
                  ? Icons.check_circle
                  : Icons.circle_outlined,
            ),
            onTap: () => task(group, s, base),
          ),
      ],
    );
  }

  Widget overview() => ExpansionTile(
    title: Text(t('Publishing overview', 'Yayın özeti')),
    tilePadding: EdgeInsets.zero,
    children: [
      for (final (i, f) in stores.indexed)
        Builder(
          builder: (context) {
            final id = f['store']['id'];
            final checks = <bool>[
              for (final group in f['setup'])
                for (final step in group['steps'])
                  lib.answer(version, id, true, step['id'])?['complete'] ==
                      true,
              if (f['registration'] != null)
                lib.answer(
                      version,
                      id,
                      true,
                      f['registration']['id'],
                    )?['complete'] ==
                    true,
              for (final group in f['tracks'])
                for (final step in group['steps'])
                  lib.answer(
                        version,
                        id,
                        false,
                        "${group['id']}.${step['id']}",
                      )?['complete'] ==
                      true,
            ];
            final done = checks.where((v) => v).length;
            return ListTile(
              title: Text(f['store']['name']),
              subtitle: LinearProgressIndicator(value: done / checks.length),
              trailing: Text('$done / ${checks.length}'),
              onTap: () => setState(() => storeIndex = i),
            );
          },
        ),
    ],
  );
  Widget media() => ExpansionTile(
    tilePadding: EdgeInsets.zero,
    title: Text(t('Screenshot requirements', 'Ekran görüntüsü gereksinimleri')),
    children: [
      FutureBuilder(
        future: rootBundle.loadString('assets/media.json'),
        builder: (context, result) {
          if (!result.hasData) return const LinearProgressIndicator();
          final slots = (jsonDecode(result.data!)['slots'] as List).where(
            (s) => s['store'] == sid,
          );
          if (slots.isEmpty) {
            return Text(
              t('Check the official console', 'Resmî konsolu kontrol edin'),
            );
          }
          return Column(
            children: [
              for (final slot in slots)
                ListTile(
                  title: Text(
                    "${slot['name']} · ${slot['minimum']}–${slot['maximum']}",
                  ),
                  subtitle: Text(
                    (slot['presets'] as List)
                        .map((p) => p.join(' × '))
                        .join(' · '),
                  ),
                ),
            ],
          );
        },
      ),
    ],
  );
  Widget dashboard() => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      title('${lib.app['name']}${lib.app['demo'] == true ? ' · Demo' : ''}'),
      Text(
        t(
          widget.remote == null
              ? 'Local checklist only. No store action is performed.'
              : 'Workspace checklist · No store action is performed.',
          widget.remote == null
              ? 'Yerel kontrol listesi. Mağazada işlem yapılmaz.'
              : 'Çalışma alanı listesi · Mağazada işlem yapılmaz.',
        ),
      ),
      panel([
        Wrap(
          spacing: 12,
          children: [
            DropdownButton<int>(
              value: version,
              items: [
                for (final (i, r) in lib.releases.indexed)
                  DropdownMenuItem(
                    value: i,
                    child: SizedBox(
                      width: 140,
                      child: Text(
                        r['version'],
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                  ),
              ],
              onChanged: (v) => setState(() => version = v!),
            ),
            FilledButton(
              onPressed: () async {
                final fields = await edit(
                  ctx,
                  t('Create release', 'Sürüm oluştur'),
                  [t('Version', 'Sürüm'), t('Release notes', 'Sürüm notları')],
                );
                if (fields != null) {
                  await save(
                    (l) => l.addRelease(fields[0], fields[1]),
                    next: 2,
                  );
                }
              },
              child: Text(t('Create release', 'Sürüm oluştur')),
            ),
          ],
        ),
        ListTile(
          title: Text(t('Release notes', 'Sürüm notları')),
          subtitle: Text(lib.releases[version]['notes'] ?? ''),
          trailing: const Icon(Icons.edit_outlined),
          onTap: () async {
            final fields = await edit(
              ctx,
              t('Release notes', 'Sürüm notları'),
              [t('Notes', 'Notlar')],
              initial: [lib.releases[version]['notes'] ?? ''],
            );
            if (fields != null && fields.first.length <= 3000) {
              await save((l) => l.releases[version]['notes'] = fields.first);
            }
          },
        ),
        Wrap(
          spacing: 6,
          children: [
            for (final (i, f) in stores.indexed)
              ChoiceChip(
                label: Text(f['store']['name']),
                selected: i == storeIndex,
                onSelected: (_) => setState(() => storeIndex = i),
              ),
          ],
        ),
        overview(),
        media(),
        OutlinedButton.icon(
          onPressed: () => browse(store['console']),
          icon: const Icon(Icons.open_in_new),
          label: Text(t('Official console', 'Resmî konsol')),
        ),
      ]),
      panel([
        title(t('App setup', 'Uygulama kurulumu')),
        for (final g in setup) stage(g, true),
      ]),
      panel([
        title(t('Testing and publishing', 'Test ve yayınlama')),
        for (final g in flow['tracks']) stage(g, false),
      ]),
    ],
  );
  void go(int i) => setState(() {
    section = '/';
    page = i;
    query = '';
  });
  @override
  Widget build(BuildContext context) => MaterialApp(
    debugShowCheckedModeBanner: false,
    navigatorKey: nav,
    scaffoldMessengerKey: messages,
    title: 'Mobimarkt',
    locale: Locale(tr ? 'tr' : 'en'),
    supportedLocales: const [Locale('en'), Locale('tr')],
    localizationsDelegates: GlobalMaterialLocalizations.delegates,
    theme: ThemeData(
      fontFamily: 'Bricolage',
      colorScheme: ColorScheme.fromSeed(
        seedColor: const Color(0xff1765e5),
        primary: const Color(0xff155aca),
      ),
      scaffoldBackgroundColor: const Color(0xfff4f7fc),
      inputDecorationTheme: const InputDecorationTheme(
        border: OutlineInputBorder(),
      ),
    ),
    home: Scaffold(
      appBar: AppBar(
        backgroundColor: Colors.white,
        leading: IconButton(
          onPressed: widget.exit ?? () => go(0),
          icon: ClipRRect(
            borderRadius: BorderRadius.circular(8),
            child: Image.asset('assets/mobimarkt-mark.png', width: 32),
          ),
        ),
        title: const Text(
          'Mobimarkt',
          style: TextStyle(fontWeight: FontWeight.bold),
        ),
        actions: [
          if (widget.remote == null)
            PopupMenuButton<String>(
              tooltip: t('Resources', 'Kaynaklar'),
              icon: const Icon(Icons.menu_book_outlined),
              onSelected: (v) => setState(() {
                page = 0;
                section = v;
              }),
              itemBuilder: (ctx) => [
                for (final e in sections.entries)
                  PopupMenuItem(value: e.key, child: Text(e.value)),
              ],
            ),
          TextButton(
            onPressed: () => setState(() {
              tr = !tr;
              status = '';
            }),
            child: Text(tr ? 'EN' : 'TR'),
          ),
        ],
      ),
      body: SafeArea(
        child: widget.remote != null
            ? SingleChildScrollView(
                padding: const EdgeInsets.all(16),
                child: dashboard(),
              )
            : IndexedStack(
                index: page == 3 ? 1 : 0,
                children: [
                  SingleChildScrollView(
                    key: ValueKey((page, section)),
                    padding: const EdgeInsets.all(16),
                    child: Center(
                      child: ConstrainedBox(
                        constraints: const BoxConstraints(maxWidth: 1080),
                        child: switch (page) {
                          0 =>
                            sections.containsKey(section) ? guide() : welcome(),
                          1 => inventory(),
                          2 => dashboard(),
                          _ => const SizedBox.shrink(),
                        },
                      ),
                    ),
                  ),
                  SingleChildScrollView(
                    padding: const EdgeInsets.all(16),
                    child: Center(
                      child: ConstrainedBox(
                        constraints: const BoxConstraints(maxWidth: 1080),
                        child: Workspace(
                          tr: tr,
                          catalog: catalog,
                          openPlanner: (context, app, store) async {
                            final library = Library.load(
                              jsonEncode({
                                'active': app['id'],
                                'apps': [app],
                              }),
                            );
                            await Navigator.of(context).push(
                              MaterialPageRoute<void>(
                                builder: (inner) => Mobimarkt(
                                  catalog,
                                  library,
                                  null,
                                  remote: store,
                                  exit: () => Navigator.pop(inner),
                                ),
                              ),
                            );
                          },
                        ),
                      ),
                    ),
                  ),
                ],
              ),
      ),
      bottomNavigationBar: widget.remote != null
          ? null
          : NavigationBar(
              selectedIndex: page,
              onDestinationSelected: go,
              destinations: [
                NavigationDestination(
                  icon: const Icon(Icons.home_outlined),
                  label: t('Home', 'Ana sayfa'),
                ),
                NavigationDestination(
                  icon: const Icon(Icons.apps),
                  label: t('Apps', 'Uygulamalar'),
                ),
                NavigationDestination(
                  icon: const Icon(Icons.fact_check_outlined),
                  label: t('Plan', 'Plan'),
                ),
                NavigationDestination(
                  icon: const Icon(Icons.lock_outline),
                  label: t('Workspace', 'Çalışma alanı'),
                ),
              ],
            ),
    ),
  );
}
