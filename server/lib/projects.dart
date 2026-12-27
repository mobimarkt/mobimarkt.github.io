part of 'service.dart';

const listingLimits = {
  'title': 400,
  'summary': 2000,
  'description': 16000,
  'subtitle': 2000,
  'keywords': 1000,
  'notes': 8000,
  'privacy': 2048,
  'support': 2048,
};
void validateListing(Json values, bool override) {
  for (final entry in values.entries) {
    final value = entry.value, limit = listingLimits[entry.key];
    check(
      limit != null &&
          (override && value == null ||
              value is String && value.length <= limit),
      422,
      'LISTING_FIELD',
    );
    if (['support', 'privacy'].contains(entry.key) &&
        value != null &&
        value != '') {
      final uri = Uri.tryParse(value);
      check(
        uri != null &&
            uri.scheme == 'https' &&
            uri.host.isNotEmpty &&
            uri.userInfo.isEmpty,
        422,
        'HTTPS_REQUIRED',
      );
    }
  }
}

bool languageTag(String locale) =>
    RegExp(r'^[a-z]{2,3}(-[A-Za-z0-9]{2,8})*$').hasMatch(locale);
void validatePlanner(Json body) {
  final versions = <String>{};
  void answers(dynamic rows) {
    check(rows is Map && rows.length <= 8);
    for (final store in rows.keys) {
      check(
        storeIds.contains(store) &&
            rows[store] is Map &&
            rows[store].length <= 100,
      );
      for (final key in rows[store].keys) {
        final entry = rows[store][key];
        final values = entry['fields'] ?? [];
        check(
          RegExp(r'^[a-z][a-z0-9.-]{0,60}$').hasMatch(key) &&
              values is List &&
              values.length <= 8 &&
              values.every((v) => v is String && v.length <= 4000) &&
              (entry['complete'] ?? false) is bool,
        );
      }
    }
  }

  answers(body['setup'] ?? {});
  check(
    body['releases'] is List &&
        body['releases'].isNotEmpty &&
        body['releases'].length <= 100,
  );
  for (final r in body['releases']) {
    check(
      versions.add(field(r, 'version', 40)) &&
          (r['notes'] ?? '') is String &&
          (r['notes'] ?? '').length <= 3000,
    );
    answers(r['answers'] ?? {});
  }
}

Json editProject(Json w, Json p, Request request, String endpoint, Json data) {
  final uid = p['id'];
  if (endpoint == 'planner') {
    final plans = w['planners'] ??= <String, dynamic>{};
    final rev = plans[uid]?['revision'] ?? 0;
    check(
      request.method == 'PUT' && (data['revision'] ?? 0) == rev,
      409,
      'STALE_PLAN',
    );
    validatePlanner(data);
    return plans[uid] = {...data, 'revision': rev + 1};
  }
  check(
    request.headers['if-match'] == '${p['revision']}',
    409,
    'STALE_REVISION',
  );
  if (endpoint == '' && request.method == 'PATCH') {
    final updated = project({...p, ...data});
    p.addAll(pick(updated, ['name', 'locale', 'android', 'ios']));
    p['listing'][p['locale']] ??= updated['listing'][p['locale']];
  } else if (endpoint == 'listing' && request.method == 'PUT') {
    final locale = field(data, 'locale', 35), store = data['store'];
    check(languageTag(locale));
    if (store != null && store != '') {
      check(
        storeIds.contains(store) &&
            data['remove'] != true &&
            p['listing'][locale] != null,
      );
      final Json values = data['overrides'] ?? <String, dynamic>{};
      validateListing(values, true);
      p['overrides']['$store/$locale'] = values;
    } else if (data['remove'] == true) {
      check(locale != p['locale'], 422, 'DEFAULT_LOCALE_REQUIRED');
      p['listing'].remove(locale);
      w['assignments'].removeWhere(
        (a) => a['projectId'] == uid && a['locale'] == locale,
      );
      p['overrides'].removeWhere((k, _) => k.endsWith('/$locale'));
    } else {
      final Json values = data['fields'] ?? <String, dynamic>{};
      validateListing(values, false);
      p['listing'][locale] = {
        for (final key in listingLimits.keys) key: values[key] ?? '',
      };
    }
  } else if (endpoint == 'store-apps' && request.method == 'POST') {
    final store = field(data, 'store'), appId = data['appId'] ?? '';
    check(storeIds.contains(store) && appId is String && appId.length <= 250);
    if (data['mode'] == 'CREATE') {
      final entry = productStores[store]!;
      return {
        'manual': {
          'reason': 'Create the app in the official console, then map its ID.',
          'console': entry['console'],
          'identifier': p[store == 'APPLE_APP_STORE' ? 'ios' : 'android'],
          'steps': [
            'Register the identifier',
            'Create the store record',
            'Link the provider ID',
          ],
        },
      };
    }
    if (appId == '') {
      p['storeApps'].remove(store);
    } else {
      check(
        !w['projects'].any(
          (v) => v['id'] != uid && v['storeApps'][store] == appId,
        ),
        409,
        'ALREADY_LINKED',
      );
      p['storeApps'][store] = appId;
    }
  } else if (endpoint == 'assignments' && request.method == 'PUT') {
    final locale = field(data, 'locale'),
        store = data['store'],
        slot = data['slot'],
        order = data['order'];
    final rows = w['assignments'] as List;
    bool same(dynamic v) =>
        v['projectId'] == uid &&
        v['locale'] == locale &&
        v['slot'] == slot &&
        v['store'] == store &&
        v['assetId'] == data['assetId'];
    if (data['remove'] == true) {
      check(rows.any(same), 404, 'ASSIGNMENT_NOT_FOUND');
      rows.removeWhere(same);
      p['revision']++;
      return p;
    }
    check(
      p['listing'][locale] != null &&
          (store == '' || storeIds.contains(store)) &&
          [
            'PHONE_SCREENSHOT',
            'TABLET_SCREENSHOT',
            'APP_ICON',
            'FEATURE_GRAPHIC',
          ].contains(slot) &&
          order is int &&
          order >= 0 &&
          order <= 999,
    );
    final asset = lookup(w['files'], 'id', data['assetId']);
    check(
      asset != null &&
          asset['projectId'] == uid &&
          asset['kind'] == 'asset' &&
          asset['screenshot'] == null,
      422,
      'ASSET_REQUIRED',
    );
    rows.removeWhere(same);
    rows.add({
      'projectId': uid,
      ...pick(data, ['assetId', 'locale', 'store', 'slot', 'order']),
    });
  } else {
    throw Problem(404, 'NOT_FOUND');
  }
  p['revision']++;
  return p;
}

Json createWorkspace(String name, String subject, String display, bool demo) {
  final uid = id();
  return {
    'id': uid,
    'slug': 'workspace-${uid.substring(0, 12)}',
    'name': name,
    'demo': demo,
    'members': [
      {'name': display, 'role': 'OWNER', 'subject': subject},
    ],
    'separateApproval': false,
    for (final key in [
      'projects',
      'connections',
      'releases',
      'assignments',
      'files',
      'apiClients',
      'invites',
    ])
      key: [],
  };
}

Future<Response> devices(
  TxSession tx,
  String subject,
  String path,
  Request request,
  bool demo,
) async {
  final parts = path.split('/');
  check(parts.length >= 7 && parts[6] == 'devices', 404, 'NOT_FOUND');
  final space = await load(tx, parts[5], true);
  membership(space, subject, demo);
  if (request.method == 'GET' && parts.length == 7) {
    final rows = await sql(
      tx,
      r'SELECT id,device_name,expires FROM mobile_grants WHERE org_id=$1 AND subject=$2 AND revoked_at IS NULL AND expires>now() ORDER BY expires DESC LIMIT 50',
      [parts[5], subject],
    );
    return jsonResponse([
      for (final row in rows)
        {
          'id': row[0],
          'name': row[1],
          'expiresAt': (row[2] as DateTime).toUtc().toIso8601String(),
        },
    ]);
  }
  check(parts.length == 8 && request.method == 'DELETE', 405, 'METHOD');
  final changed = await sql(
    tx,
    r'UPDATE mobile_grants SET revoked_at=now() WHERE org_id=$1 AND subject=$2 AND id::text=$3 AND revoked_at IS NULL RETURNING id',
    [parts[5], subject, parts[7]],
  );
  check(changed.isNotEmpty, 404, 'NOT_FOUND');
  return jsonResponse({'status': 'revoked'});
}
