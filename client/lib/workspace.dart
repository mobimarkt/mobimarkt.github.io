import 'dart:convert';

import 'package:uuid/uuid.dart';

import 'package:file_selector/file_selector.dart';
import 'package:url_launcher/url_launcher.dart';

import 'package:flutter/foundation.dart';
import 'package:material_ui/material_ui.dart';
import 'package:http/http.dart' as http;

import 'api.dart';
import 'forms.dart';
import 'plan.dart';
import 'storage.dart' if (dart.library.js_interop) 'storage_web.dart';

part 'account_tools.dart';
part 'release_tools.dart';

class Workspace extends StatefulWidget {
  final bool tr;
  final Catalog catalog;
  final Future<void> Function(BuildContext, Json, Future<Json> Function(Json))
  openPlanner;
  const Workspace({
    required this.tr,
    required this.catalog,
    required this.openPlanner,
    super.key,
  });
  @override
  State<Workspace> createState() => _Workspace();
}

class _Workspace extends State<Workspace> {
  MobileApi? api;
  Json? pair, profile;
  Json session = {}, details = {}, billing = {}, studio = {}, media = {};
  List devices = [];
  List projects = [], releases = [], files = [], tokens = [];
  bool loading = false;
  String message = '', org = '';
  String t(String a, String b) => widget.tr ? b : a;
  final origin = TextEditingController(
    text: const String.fromEnvironment('MOBIMARKT_API_ORIGIN'),
  );
  static const external = String.fromEnvironment('MOBIMARKT_CONSOLE_ORIGIN');
  @override
  void initState() {
    super.initState();
    if (kIsWeb && external.isEmpty && Uri.base.host != 'mobimarkt.github.io') {
      run(refresh);
    }
  }

  @override
  void dispose() {
    origin.dispose();
    api?.close();
    super.dispose();
  }

  Future<void> run(Future<void> Function() fn) async {
    if (loading) return;
    setState(() {
      loading = true;
      message = '';
    });
    try {
      await fn();
    } catch (e) {
      message = '$e';
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  Future<dynamic> call(
    String path, {
    Json? body,
    String method = 'GET',
    int? revision,
    String? key,
  }) async {
    if (!kIsWeb) {
      return api!.request(
        path,
        body: body,
        method: method,
        revision: revision,
        key: key,
      );
    }
    final url = path.startsWith('/api/')
        ? path
        : '/api/console/workspaces/${Uri.encodeComponent(org)}$path';
    final req = http.Request(method, Uri.base.resolve(url));
    if (body != null) {
      req.headers['Content-Type'] = 'application/json';
      req.body = jsonEncode(body);
    }
    if (key != null) req.headers['Idempotency-Key'] = key;
    if (revision != null) req.headers['If-Match'] = '$revision';
    final res = await http.Response.fromStream(await req.send());
    if (!(res.headers['content-type'] ?? '').contains('application/json')) {
      throw const FormatException(
        'Account access is not configured on this site.',
      );
    }
    final data = jsonDecode(utf8.decode(res.bodyBytes));
    if (res.statusCode >= 400) throw Failure('HTTP', data['error']['message']);
    return data;
  }

  Future<void> refresh() async {
    if (kIsWeb) {
      session = await call('/api/console/session');
      final List ws = session['workspaces'];
      if (ws.isEmpty) {
        profile = null;
        return;
      }
      if (org.isEmpty && Uri.base.path.startsWith('/w/')) {
        org = Uri.base.pathSegments[1];
      }
      if (!ws.any((w) => w['slug'] == org)) org = ws.first['slug'];
    }
    profile = null;
    details = {};
    billing = {};
    studio = {};
    media = {};
    devices = [];
    projects = [];
    releases = [];
    files = [];
    tokens = [];
    profile = await call('/session');
    projects = await call('/projects');
    releases = await call('/releases');
    if (kIsWeb) {
      details = await call('/details');
      billing = await call('/billing');
      studio = await call('/ai');
      media = await call('/api/console/media-catalog');
      devices = await call(
        '/api/mobile/v1/workspaces/${profile!['workspaceId']}/devices',
      );
      files = await call('/files');
      tokens = admin ? await call('/automation') : [];
    }
  }

  Future<void> connect() async {
    api?.close();
    api = MobileApi(origin.text);
    pair = await api!.begin();
    if (!mounted) return;
    setState(() {});
    try {
      await api!.poll(pair!);
      await refresh();
    } finally {
      pair = null;
    }
  }

  bool get admin => ['OWNER', 'ADMIN'].contains(profile?['role']);
  Future<void> upload(Json p) async {
    final file = await openFile(
      acceptedTypeGroups: [
        const XTypeGroup(
          label: 'Build / media',
          uniformTypeIdentifiers: ['public.data'],
          extensions: ['png', 'jpg', 'jpeg', 'apk', 'aab', 'ipa'],
        ),
      ],
    );
    if (file == null || !mounted) return;
    final ok = await edit(
      context,
      t('Upload private file', 'Özel dosya yükle'),
      [],
      help: '${profile!['workspaceName']} / ${p['name']} / ${file.name}',
      button: t('Upload', 'Yükle'),
    );
    if (ok == null) return;
    if (await file.length() > 256 * 1024 * 1024) {
      throw const FormatException('256 MB maximum');
    }
    final req = http.Request(
      'POST',
      Uri.base
          .resolve('/api/console/workspaces/$org/projects/${p['id']}/files')
          .replace(queryParameters: {'name': file.name}),
    );
    req.bodyBytes = await file.readAsBytes();
    final res = await http.Response.fromStream(await req.send());
    if (res.statusCode != 200) {
      throw const FormatException('Upload failed. Check file type and size.');
    }
    await refresh();
  }

  Future<void> issue(Json p) async {
    final ok = await edit(
      context,
      'Create CLI token',
      [],
      help: '${p['name']} · Read and create drafts for 24 hours.',
      complete: profile?['role'] == 'OWNER' ? false : null,
      checkboxLabel: t(
        'Allow submission of approved targets',
        'Onaylı hedefleri gönderme izni ver',
      ),
      button: 'Create token',
    );
    if (ok == null) return;
    final data = await call(
      '/automation',
      method: 'POST',
      body: {
        'projectId': p['id'],
        'draft': true,
        'submit': ok.isNotEmpty && ok.last == 'true',
      },
    );
    if (!mounted) return;
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Save securely · shown once'),
        content: SelectableText(
          'MOBIMARKT_WORKSPACE=$org\nMOBIMARKT_API_TOKEN=${data['token']}',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('Close'),
          ),
        ],
      ),
    );
    await refresh();
  }

  Future<void> listing(Json p, String locale) async {
    final path = '/projects/${p['id']}/listing/${Uri.encodeComponent(locale)}';
    final l = await call(path);
    if (!mounted) return;
    final editAllowed = profile!['scopes'].contains('metadata');
    final fields = await edit(
      context,
      l['title'],
      ['Summary', 'Description', 'Notes'],
      initial: [l['summary'], l['description'], l['notes']],
      button: editAllowed ? 'Save' : 'Close',
    );
    if (fields != null && editAllowed) {
      await call(
        path,
        method: 'PATCH',
        revision: l['revision'],
        body: {
          'summary': fields[0],
          'description': fields[1],
          'notes': fields[2],
        },
      );
      await refresh();
    }
  }

  Future<void> confirm() async {
    final values = await edit(
      context,
      t('Pair device', 'Cihaz eşleştir'),
      ['Code'],
      help: t(
        'Only confirm a code from your own device.',
        'Yalnızca kendi cihazınızdaki kodu onaylayın.',
      ),
      button: t('Confirm', 'Onayla'),
    );
    if (values == null) return;
    await call(
      '/api/mobile/v1/pair/confirm',
      method: 'POST',
      body: {'workspaceId': profile!['workspaceId'], 'userCode': values.first},
    );
    message = t('Device paired', 'Cihaz eşleştirildi');
  }

  @override
  Widget build(BuildContext context) => Card(
    color: Colors.white,
    child: Padding(
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        spacing: 14,
        children: [
          Text(
            profile?['workspaceName'] ?? 'Mobimarkt Console',
            style: Theme.of(context).textTheme.headlineSmall,
          ),
          if (loading) const LinearProgressIndicator(),
          if (kIsWeb && Uri.base.queryParameters['notice'] == 'registered')
            Text(
              t(
                'Sign in again with your authenticator.',
                'Doğrulama kodunuzla tekrar oturum açın.',
              ),
            ),
          if (message.isNotEmpty) Text(message),
          if (profile == null) ...[
            if (kIsWeb) ...[
              if (external.isNotEmpty)
                FilledButton(
                  onPressed: () => browse(originFor(external)),
                  child: Text(t('Open console', 'Konsolu aç')),
                ),
              if (session['demoAvailable'] == true)
                FilledButton(
                  onPressed: () => postForm('/auth/demo', {}),
                  child: const Text('Demo · Studio Notes'),
                ),
              if (session['oidcAvailable'] == true)
                for (final action in ['login', 'register'])
                  OutlinedButton(
                    onPressed: () => run(() => accountStart(action)),
                    child: Text(
                      action == 'login'
                          ? t('Sign in', 'Oturum aç')
                          : t('Create account', 'Hesap oluştur'),
                    ),
                  ),
              if (!loading &&
                  session['oidcAvailable'] != true &&
                  external.isEmpty)
                Text(
                  t(
                    'Private sign-in is unavailable.',
                    'Özel oturum açma kullanılamıyor.',
                  ),
                ),
            ] else ...[
              TextField(
                controller: origin,
                enabled: !loading,
                decoration: const InputDecoration(
                  labelText: 'HTTPS console URL',
                ),
              ),
              FilledButton(
                onPressed: loading ? null : () => run(connect),
                child: Text(t('Pair device', 'Cihaz eşleştir')),
              ),
              if (pair != null) ...[
                SelectableText(
                  pair!['userCode'],
                  style: Theme.of(context).textTheme.headlineMedium,
                ),
                OutlinedButton(
                  onPressed: () => browse(pair!['verificationUri']),
                  child: Text(pair!['verificationUri']),
                ),
              ],
            ],
          ] else ...[
            Text(
              '${profile!['name']} · ${profile!['role']}${profile!['demo'] == true ? ' · DEMO' : ''}',
            ),
            if (kIsWeb)
              DropdownButton<String>(
                isExpanded: true,
                value: org,
                items: [
                  for (final w in session['workspaces'])
                    DropdownMenuItem(
                      value: w['slug'] as String,
                      child: Text(w['name']),
                    ),
                ],
                onChanged: loading
                    ? null
                    : (v) => run(() async {
                        org = v!;
                        profile = null;
                        projects = [];
                        releases = [];
                        await refresh();
                      }),
              ),
            Wrap(
              spacing: 10,
              children: [
                if (kIsWeb)
                  OutlinedButton(
                    onPressed: () => run(confirm),
                    child: Text(t('Pair device', 'Cihaz eşleştir')),
                  ),
                if (kIsWeb && profile!['scopes'].contains('metadata'))
                  FilledButton(
                    onPressed: () => run(() => projectEditor()),
                    child: Text(t('Add project', 'Proje ekle')),
                  ),
                IconButton(
                  onPressed: () => run(refresh),
                  icon: const Icon(Icons.refresh),
                ),
                TextButton(
                  onPressed: () => run(() async {
                    if (kIsWeb) {
                      postForm('/auth/logout', {});
                      return;
                    }
                    await call('/session', method: 'DELETE');
                    api?.close();
                    profile = null;
                    projects = [];
                    releases = [];
                  }),
                  child: Text(t('Sign out', 'Çıkış')),
                ),
              ],
            ),
            if (kIsWeb) ...workspaceTools(),
            Text(
              t('Projects', 'Projeler'),
              style: Theme.of(context).textTheme.titleLarge,
            ),
            for (final p in projects)
              ExpansionTile(
                title: Text(p['name']),
                subtitle: Text('${p['android']}  ${p['ios']}'),
                children: [
                  if (kIsWeb) ...[
                    ...projectTools(p),
                    for (final file in files.where(
                      (f) => f['projectId'] == p['id'],
                    ))
                      ListTile(
                        title: Text(file['name']),
                        subtitle: Text(file['inspection'] ?? ''),
                        trailing: file['inspection'] == 'DEMO_FIXTURE'
                            ? null
                            : const Icon(Icons.download),
                        onTap: file['inspection'] == 'DEMO_FIXTURE'
                            ? null
                            : () => launchUrl(
                                Uri.base.resolve(
                                  '/api/console/workspaces/$org/files/${file['id']}/content',
                                ),
                              ),
                      ),
                    if (profile!['scopes'].contains('metadata'))
                      TextButton(
                        onPressed: () => run(() => upload(p)),
                        child: Text(
                          t('Upload private file', 'Özel dosya yükle'),
                        ),
                      ),
                    if (admin) ...[
                      TextButton(
                        onPressed: () => run(() => issue(p)),
                        child: const Text('Create CLI token'),
                      ),
                      for (final token in tokens.where(
                        (v) => v['projectId'] == p['id'],
                      ))
                        ListTile(
                          title: Text(token['label']),
                          subtitle: Text(token['expiresAt']),
                          trailing: TextButton(
                            onPressed: () => run(() async {
                              await call(
                                '/automation/${token['id']}',
                                method: 'DELETE',
                              );
                              await refresh();
                            }),
                            child: const Text('Revoke'),
                          ),
                        ),
                    ],
                  ],
                  for (final loc in p['locales'])
                    ListTile(
                      title: Text('Listing · $loc'),
                      onTap: () => run(() => listing(p, loc)),
                    ),
                  if (kIsWeb && profile!['scopes'].contains('metadata'))
                    TextButton(
                      onPressed: () => run(() => releaseEditor(p)),
                      child: const Text('Create release'),
                    ),
                ],
              ),
            Text(
              t('Releases', 'Sürümler'),
              style: Theme.of(context).textTheme.titleLarge,
            ),
            for (final r in releases)
              ExpansionTile(
                title: Text('${r['projectName']} · ${r['version']}'),
                subtitle: Text(r['notes'] ?? ''),
                children: [
                  ...releaseActions(r),
                  if (profile!['scopes'].contains('metadata') &&
                      r['operationId'] == null)
                    TextButton(
                      onPressed: () => run(() async {
                        final fields = await edit(
                          context,
                          'Release notes',
                          ['Notes'],
                          initial: [r['notes'] ?? ''],
                        );
                        if (fields != null) {
                          await call(
                            '/releases/${r['id']}/notes',
                            method: 'PATCH',
                            revision: r['revision'],
                            body: {'notes': fields.first},
                          );
                          await refresh();
                        }
                      }),
                      child: const Text('Edit notes'),
                    ),
                ],
              ),
          ],
        ],
      ),
    ),
  );
}
