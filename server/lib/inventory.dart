part of 'service.dart';

final packageId = RegExp(r'^[A-Za-z][A-Za-z0-9_-]*(\.[A-Za-z0-9_-]+)+$');
bool admin(Json actor) => ['OWNER', 'ADMIN'].contains(actor['role']);
Future<dynamic> remoteJson(
  http.Request request, {
  int limit = 4194304,
  int seconds = 20,
}) async {
  request.followRedirects = false;
  try {
    final response = await request.send().timeout(Duration(seconds: seconds));
    final bytes = BytesBuilder(copy: false);
    await for (final chunk in response.stream.timeout(
      Duration(seconds: seconds),
    )) {
      check(bytes.length + chunk.length <= limit, 502, 'RESPONSE_LIMIT');
      bytes.add(chunk);
    }
    check(
      response.statusCode >= 200 && response.statusCode < 300,
      502,
      'PROVIDER_REQUEST_FAILED',
    );
    return jsonDecode(utf8.decode(bytes.takeBytes()));
  } on Problem {
    rethrow;
  } catch (_) {
    throw Problem(502, 'PROVIDER_UNAVAILABLE');
  }
}

List<Json> validateInventory(String store, List rows) {
  final ids = <String>{};
  check(storeIds.contains(store) && rows.length <= 5000, 422, 'APP_COUNT');
  return rows.map((v) {
    check(v is Json);
    final key = field(v, 'id', 250),
        name = field(v, 'name'),
        pkg = v['identifier'],
        state = v['state'] ?? 'UNKNOWN';
    final tracks = v['channels'] ?? {};
    check(
      ids.add(key) &&
          RegExp(r'^[a-zA-Z0-9._:-]+$').hasMatch(key) &&
          !RegExp(r'[\x00-\x1F]').hasMatch(name) &&
          pkg is String &&
          pkg.length <= 255 &&
          (packageId.hasMatch(pkg) || pkg == '' && store == 'SAMSUNG_GALAXY') &&
          (store != 'GOOGLE_PLAY' || pkg == key) &&
          [
            'LIVE',
            'UNPUBLISHED',
            'REVIEW',
            'REMOVED',
            'DRAFT',
            'UNKNOWN',
          ].contains(state) &&
          tracks is Map &&
          tracks.keys.every(
            (k) =>
                channels(store).contains(k) &&
                tracks[k] is String &&
                tracks[k].length <= 80,
          ),
      422,
      'APP_RECORD',
    );
    return <String, dynamic>{
      'name': name,
      'id': key,
      'identifier': pkg,
      'state': state,
      'channels': tracks,
    };
  }).toList();
}

typedef FetchStore = Future<dynamic> Function(
  Uri uri,
  String token,
  String? account,
);

class StoreReader {
  final String? root;
  final FetchStore fetch;
  StoreReader(this.root, {FetchStore? send})
    : fetch =
          send ??
          ((uri, token, account) => remoteJson(
            http.Request('GET', uri)
              ..headers.addAll({
                'authorization': 'Bearer $token',
                if (account != null) 'service-account-id': account,
              }),
          ));
  Future<String> token(String org, String key) async {
    check(root != null && root!.isNotEmpty, 409, 'NOT_CONFIGURED');
    final file = File('$root/$org/$key.token');
    check(
      await file.exists() && await file.length() <= 16386,
      409,
      'NOT_CONFIGURED',
    );
    final value = (await file.readAsString()).trim();
    check(RegExp(r'^[!-~]{1,16384}$').hasMatch(value), 409, 'TOKEN');
    return value;
  }

  Future<List<Json>> read(String org, String store) async {
    check(storeIds.take(3).contains(store), 409, 'NOT_CONFIGURED');
    final secret = await token(org, store);
    final rows = <Json>[];
    if (store == 'SAMSUNG_GALAXY') {
      final list = await fetch(
        Uri.parse('https://devapi.samsungapps.com/seller/contentList'),
        secret,
        await token(org, 'SAMSUNG_SERVICE_ACCOUNT'),
      );
      check(list is List, 502, 'STORE_READ');
      final groups = <String, List>{};
      for (final v in list) {
        (groups[v['contentId'].toString()] ??= []).add(v);
      }
      for (final e in groups.entries) {
        final states = e.value.map((r) => r['contentStatus']);
        rows.add({
          'id': e.key,
          'name': e.value.first['contentName'],
          'identifier': '',
          'state': states.contains('FOR_SALE')
              ? 'LIVE'
              : states.contains('UNDER_CONTENT_REVIEW')
              ? 'REVIEW'
              : states.every((s) => s == 'REGISTERING')
              ? 'DRAFT'
              : 'UNKNOWN',
        });
      }
    } else {
      final play = store == 'GOOGLE_PLAY';
      final base = play
          ? 'https://playdeveloperreporting.googleapis.com/v1beta1/apps:search'
          : 'https://api.appstoreconnect.apple.com/v1/apps';
      var next = play
          ? '$base?pageSize=200'
          : '$base?limit=100&include=appStoreVersions&fields%5Bapps%5D=name,bundleId,appStoreVersions&fields%5BappStoreVersions%5D=platform,appStoreState';
      final seen = <String>{};
      while (next.isNotEmpty) {
        check(
          next.startsWith('$base?') && seen.length < 100 && seen.add(next),
          502,
          'PAGINATION',
        );
        final result = await fetch(Uri.parse(next), secret, null);
        if (play) {
          check(result['apps'] is List || result.isEmpty, 502, 'STORE_READ');
          for (final a in result['apps'] ?? []) {
            final pkg = a['packageName'];
            rows.add({
              'id': pkg,
              'identifier': pkg,
              'name': (a['displayName'] ?? '').trim().isEmpty
                  ? pkg
                  : a['displayName'],
            });
          }
          final page = result['nextPageToken'] ?? '';
          next = page == ''
              ? ''
              : '$base?pageSize=200&pageToken=${Uri.encodeQueryComponent(page)}';
        } else {
          check(result['data'] is List, 502, 'STORE_READ');
          final versions = {
            for (final v in result['included'] ?? [])
              if (v['type'] == 'appStoreVersions' &&
                  v['attributes']['platform'] == 'IOS')
                v['id']: v['attributes']['appStoreState'],
          };
          for (final a in result['data']) {
            final statuses = [
              for (final v
                  in a['relationships']?['appStoreVersions']?['data'] ?? [])
                if (versions.containsKey(v['id'])) versions[v['id']],
            ];
            final state =
                statuses.any(
                  (s) =>
                      ['READY_FOR_SALE', 'READY_FOR_DISTRIBUTION'].contains(s),
                )
                ? 'LIVE'
                : statuses.any(
                    (s) => ['IN_REVIEW', 'WAITING_FOR_REVIEW'].contains(s),
                  )
                ? 'REVIEW'
                : statuses.isEmpty
                ? 'UNKNOWN'
                : statuses.every((s) => s == 'PREPARE_FOR_SUBMISSION')
                ? 'DRAFT'
                : statuses.every(
                    (s) => [
                      'REMOVED_FROM_SALE',
                      'DEVELOPER_REMOVED_FROM_SALE',
                    ].contains(s),
                  )
                ? 'REMOVED'
                : 'UNKNOWN';
            rows.add({
              'id': a['id'],
              'name': a['attributes']['name'],
              'identifier': a['attributes']['bundleId'],
              'state': state,
            });
          }
          next = result['links']?['next'] ?? '';
        }
        check(rows.length <= 5000, 502, 'STORE_LIMIT');
      }
    }
    return validateInventory(store, rows);
  }

  Future<Json> tracks(String org, String pkg, String closed) async {
    check(
      packageId.hasMatch(pkg) &&
          pkg.length <= 250 &&
          (closed == '' ||
              RegExp(r'^[a-zA-Z0-9_-]{1,80}$').hasMatch(closed) &&
                  !['qa', 'production', 'beta'].contains(closed)),
    );
    final secret = await token(org, 'GOOGLE_PLAY_PUBLISHER');
    final tracks = <String, dynamic>{};
    for (final e in {
      'production': 'production',
      'internal': 'qa',
      'open': 'beta',
      if (closed.isNotEmpty) 'closed': closed,
    }.entries) {
      try {
        final result = await fetch(
          Uri.parse(
            'https://androidpublisher.googleapis.com/androidpublisher/v3/applications/$pkg/tracks/${e.value}/releases',
          ),
          secret,
          null,
        );
        check(result['releases'] is List || result.isEmpty, 502, 'STORE_READ');
        final List items = result['releases'] ?? [];
        final states = items.map(
          (r) => (r['releaseLifecycleState'] ?? '').replaceFirst(
            'RELEASE_LIFECYCLE_STATE_',
            '',
          ),
        );
        final codes = <int>{
          for (final r in items)
            for (final a in r['activeArtifacts'] ?? [])
              if (int.tryParse(a['versionCode'].toString()) case final int code)
                code,
        };
        tracks[e.key] = {
          'track': e.value,
          'state': states.contains('PUBLISHED')
              ? 'LIVE'
              : states.contains('IN_REVIEW')
              ? 'REVIEW'
              : states.contains('DRAFT')
              ? 'DRAFT'
              : states.any(
                  (v) => [
                    'NOT_SENT_FOR_REVIEW',
                    'NOT_APPROVED',
                    'APPROVED_NOT_PUBLISHED',
                  ].contains(v),
                )
              ? 'UNPUBLISHED'
              : 'UNKNOWN',
          'versionCodes': codes.toList()..sort((a, b) => b.compareTo(a)),
          'count': items.length,
        };
      } on Problem {
        if (e.key == 'production') rethrow;
      }
    }
    return {'updatedAt': now(), 'tracks': tracks};
  }
}

Future<Json> inventory(
  Json w,
  Json actor,
  String path,
  Json body,
  String method,
) async {
  final link = path == '/inventory/project';
  check(admin(actor) || link && actor['role'] == 'DEVELOPER', 403, 'FORBIDDEN');
  final projects = w['projects'] as List;
  final data = w['inventory'] ??= <String, dynamic>{};
  final store = path == '/inventory/play-tracks'
      ? 'GOOGLE_PLAY'
      : path == '/connections' || link
      ? field(body, 'store')
      : path.split('/')[2];
  check(storeIds.contains(store));
  final prior = lookup(w['connections'], 'store', store);
  if (path == '/connections' && method == 'POST') {
    final label = field(body, 'label');
    if (prior?['label'] != label) {
      data.remove(store);
      if (store == 'GOOGLE_PLAY') w.remove('playReports');
    }
    w['connections'].removeWhere((c) => c['store'] == store);
    final record = {
      'store': store,
      'label': label,
      'state': w['demo'] ? 'DEMO' : 'MANUAL',
      'updatedAt': now(),
      'region': 'Account-specific',
    };
    w['connections'].add(record);
    return record;
  }
  check(prior != null, 409, 'CONNECT_STORE');
  if (link && method == 'POST') {
    final app = lookup(data[store]?['apps'], 'id', field(body, 'id', 250));
    if (app == null) throw Problem(404, 'APP_NOT_FOUND');
    final key = store == 'APPLE_APP_STORE' ? 'ios' : 'android';
    final pkg = app['identifier'] == ''
        ? field(body, 'identifier', 255)
        : app['identifier'];
    check(packageId.hasMatch(pkg));
    final matches = projects.where((p) => p[key] == pkg);
    check(
      matches.length <= 1 &&
          !projects.any((p) => p['storeApps'][store] == app['id']) &&
          matches.firstOrNull?['storeApps'][store] == null,
      409,
      'ALREADY_LINKED',
    );
    final p =
        matches.firstOrNull ??
        project({
          'name': app['name'],
          'locale': 'en-US',
          'android': '',
          'ios': '',
          key: pkg,
        });
    if (matches.isEmpty) {
      projects.add(p);
    } else {
      p['revision']++;
    }
    p['storeApps'][store] = app['id'];
    return p;
  }
  final reader = StoreReader(Platform.environment['MOBIMARKT_STORE_TOKEN_DIR']);
  if (path == '/inventory/play-tracks' && method == 'POST') {
    final p = lookup(projects, 'id', body['projectId']);
    check(
      w['demo'] == false &&
          data[store]?['source'] == 'API' &&
          p != null &&
          p['android'] == p['storeApps'][store] &&
          lookup(data[store]?['apps'], 'id', p['android']) != null,
      403,
      'API_INVENTORY_REQUIRED',
    );
    final report = await reader.tracks(
      w['id'],
      p!['android'],
      body['closed'] ?? '',
    );
    (w['playReports'] ??= <String, dynamic>{})[p['android']] = report;
    return report;
  }
  final live = path == '/inventory/$store/refresh' && method == 'POST';
  check(
    live
        ? w['demo'] == false
        : method == 'PUT' &&
              path == '/inventory/$store' &&
              body['apps'] is List,
  );
  final rows = live
      ? await reader.read(w['id'], store)
      : validateInventory(store, body['apps']);
  data[store] = {
    'apps': rows,
    'source': live ? 'API' : 'IMPORT',
    'updatedAt': now(),
  };
  if (store == 'GOOGLE_PLAY') w.remove('playReports');
  return {'count': rows.length};
}
