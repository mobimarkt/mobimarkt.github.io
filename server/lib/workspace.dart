part of 'service.dart';

Json pick(Json source, List<String> keys) => {
  for (final key in keys)
    if (source.containsKey(key)) key: source[key],
};
Json project(Json data) {
  data = {'android': '', 'ios': '', 'locale': 'en-US', ...data};
  final name = field(data, 'name'), locale = field(data, 'locale', 35);
  check(RegExp(r'^[a-z]{2,3}(-[a-zA-Z0-9]{2,8})*$').hasMatch(locale));
  for (final key in ['android', 'ios']) {
    check(
      data[key] is String &&
          data[key].length <= 255 &&
          (data[key] == '' || packageId.hasMatch(data[key])),
    );
  }
  return {
    'id': id(),
    'name': name,
    'locale': locale,
    'android': data['android'],
    'ios': data['ios'],
    'revision': 1,
    'listing': {
      locale: {'title': name, 'summary': '', 'description': '', 'notes': ''},
    },
    'storeApps': {},
    'overrides': {},
  };
}

Future<Json> load(TxSession tx, String value, bool byId) async {
  final rows = await sql(
    tx,
    'SELECT data FROM workspaces WHERE ${byId ? 'id::text' : 'slug'}=\$1 FOR UPDATE',
    [value],
  );
  check(rows.isNotEmpty, 404, 'NOT_FOUND');
  return rows.first[0] as Json;
}

Json membership(Json w, String subject, bool demo) {
  final member = (w['members'] as List)
      .where((m) => m['subject'] == subject)
      .firstOrNull;
  check(
    w['demo'] == demo &&
        member != null &&
        [
          'OWNER',
          'ADMIN',
          'DEVELOPER',
          'RELEASE_MANAGER',
          'VIEWER',
          'AUDITOR',
        ].contains(member['role']),
    404,
    'NOT_FOUND',
  );
  return member;
}

Future<Response> workspace(
  TxSession tx,
  Request r,
  String path,
  Json body,
  Json w,
  Json actor,
  bool mobile,
) async {
  final role = actor['role'];
  final edit = ['OWNER', 'ADMIN', 'DEVELOPER'].contains(role);
  final projects = w['projects'] as List, releases = w['releases'] as List;
  final get = r.method == 'GET';
  if (!mobile && (path == '/ai' || path.startsWith('/ai/')))
    return jsonResponse(
      await Studio(tx, w, actor).settings(path, r.method, body),
    );
  if (!mobile && get && (path == '/' || path == '/details')) {
    final audit = admin(actor) || ['AUDITOR', 'RELEASE_MANAGER'].contains(role)
        ? await sql(
            tx,
            r'SELECT data FROM audit_events WHERE org_id=$1 ORDER BY sequence DESC LIMIT 80',
            [w['id']],
          )
        : [];
    return jsonResponse({
      ...pick(w, [
        'id',
        'slug',
        'name',
        'demo',
        'connections',
        'assignments',
        'inventory',
        'playReports',
        'planners',
        'separateApproval',
        'projects',
      ]),
      'currentRole': role,
      'audit': [for (final row in audit) row[0]],
      'members': [
        for (final m in w['members']) pick(m, ['role', 'name']),
      ],
    });
  }
  if (path == '/session' && get)
    return jsonResponse({
      'workspaceName': w['name'],
      'workspaceId': w['id'],
      'demo': w['demo'],
      'role': role,
      'name': actor['name'],
      'scopes': ['read', if (edit) 'metadata', if (canSubmit(actor)) 'submit'],
    });
  Json summary(Json p) => {
    ...pick(p, ['id', 'name', 'locale', 'android', 'ios', 'revision']),
    'locales': p['listing'].keys.toList(),
    if (!mobile) ...pick(p, ['storeApps', 'listing', 'overrides']),
    'storeCount': p['storeApps'].length,
  };
  Json view(Json release) => {
    ...pick(release, [
      'id',
      'projectId',
      'version',
      'revision',
      'createdAt',
      'notes',
      'operationId',
    ]),
    if (!mobile) ...pick(release, ['sourceCommit', 'plan']),
    if (validPlan(w, release, approved: true) && release['operationId'] == null)
      'approvedPlan': {
        ...pick(release['plan'], ['id', 'hash', 'expiresAt']),
        'approvingName': release['plan']['approval']['by'],
        'targets': [
          for (final t in release['targets'])
            if (t['state'] == 'APPROVED')
              pick(t, ['id', 'store', 'state', 'note', 'updatedAt']),
        ],
      },
    'projectName': projects.firstWhere(
      (p) => p['id'] == release['projectId'],
    )['name'],
    'targets': [
      for (final t in release['targets'])
        pick(t, [
          'id',
          'store',
          'state',
          'note',
          'updatedAt',
          if (!mobile) 'buildId',
          if (!mobile) 'track',
        ]),
    ],
  };
  if (!mobile && get && path == '/files')
    return jsonResponse([
      for (final f in w['files'])
        pick(f, [
          'id',
          'projectId',
          'name',
          'format',
          'kind',
          'bytes',
          'inspection',
          'width',
          'height',
          'sha256',
          'screenshot',
          'identifier',
        ]),
    ]);
  if (!mobile &&
      get &&
      path == '/automation' &&
      ['OWNER', 'ADMIN'].contains(role))
    return jsonResponse([
      for (final c in w['apiClients'])
        pick(c, ['id', 'projectId', 'label', 'expiresAt', 'scopes']),
    ]);
  if (path == '/projects' && get)
    return jsonResponse(projects.map((p) => summary(p)).toList());
  if (path == '/releases' && get)
    return jsonResponse(releases.map((p) => view(p)).toList());
  final command = RegExp(
    r'^/releases/[^/]+/(?:preflight|approve|deploy|submit|plans/[^/]+/approve|targets/[^/]+/(?:retry|cancel|manual))$',
  ).hasMatch(path);
  if (!get && !command) check(edit, 403, 'FORBIDDEN');
  Future<Response> save(Json data, String action) async {
    await sql(tx, r'UPDATE workspaces SET data=$1 WHERE id=$2', [w, w['id']]);
    final audit = id();
    await sql(
      tx,
      r'INSERT INTO audit_events(id,org_id,data) VALUES($1,$2,$3)',
      [
        audit,
        w['id'],
        {
          'id': audit,
          'actor': actor['name'],
          'action': action,
          'at': now(),
          'mobile': mobile,
        },
      ],
    );
    return jsonResponse(data);
  }

  if (!mobile && path == '/automation' && r.method == 'POST') {
    check(['OWNER', 'ADMIN'].contains(role), 403, 'FORBIDDEN');
    if (body['submit'] == true) check(role == 'OWNER', 403, 'FORBIDDEN');
    final pid = field(body, 'projectId');
    check(projects.any((p) => p['id'] == pid));
    final token = 'md_${randomToken()}',
        uid = id(),
        expires = DateTime.now()
            .toUtc()
            .add(const Duration(days: 1))
            .toIso8601String();
    w['apiClients'].add({
      'id': uid,
      'projectId': pid,
      'by': actor['subject'],
      'label': 'CLI',
      'hash': hash(token),
      'scopes': [
        'read',
        if (body['draft'] == true) 'draft',
        if (body['submit'] == true) 'submit',
      ],
      'expiresAt': expires,
    });
    return save({
      'id': uid,
      'token': token,
      'expiresAt': expires,
    }, 'automation.created');
  }
  if (!mobile && path.startsWith('/automation/') && r.method == 'DELETE') {
    check(['OWNER', 'ADMIN'].contains(role), 403, 'FORBIDDEN');
    w['apiClients'].removeWhere((v) => v['id'] == path.split('/').last);
    return save({'status': 'revoked'}, 'automation.revoked');
  }
  if (!mobile &&
      !get &&
      (path == '/connections' || path.startsWith('/inventory/')))
    return save(
      await inventory(w, actor, path, body, r.method),
      'inventory.updated',
    );
  if (path == '/projects' && !mobile && r.method == 'POST') {
    final p = project(body);
    projects.add(p);
    return save(summary(p), 'project.created');
  }
  final parts = path.split('/');
  check(
    parts.length >= 3 && ['projects', 'releases'].contains(parts[1]),
    404,
    'NOT_FOUND',
  );
  final isProject = parts[1] == 'projects';
  final item =
      (isProject ? projects : releases)
              .where((p) => p['id'] == parts[2])
              .firstOrNull
          as Json?;
  if (item == null) throw Problem(404, 'NOT_FOUND');
  if (!mobile && isProject && parts.length == 4 && r.method == 'POST') {
    final studio = Studio(tx, w, actor);
    if (parts.last == 'screenshot-drafts')
      return save(
        await studio.render(item, body, r.headers['idempotency-key'] ?? ''),
        'screenshot.drafted',
      );
    if (parts.last == 'screenshot-review')
      return save(studio.review(item, body), 'screenshot.reviewed');
  }
  if (!mobile &&
      isProject &&
      get &&
      parts.length == 4 &&
      parts.last == 'builds')
    return jsonResponse([
      for (final f in w['files'])
        if (f['projectId'] == item['id'] && f['kind'] == 'build') f,
    ]);
  if (!mobile &&
      isProject &&
      !get &&
      (parts.length == 3 ||
          parts.length == 4 &&
              [
                'listing',
                'planner',
                'store-apps',
                'assignments',
              ].contains(parts.last)))
    return save(
      editProject(w, item, r, parts.length == 3 ? '' : parts.last, body),
      'project.updated',
    );
  if (get && !isProject && parts.length == 3) return jsonResponse(view(item));
  if (!isProject &&
      get &&
      !mobile &&
      parts.length == 4 &&
      parts.last == 'report')
    return jsonResponse({
      'workspace': w['name'],
      'demo': w['demo'],
      'release': view(item),
    });
  if (command)
    return save(
      await transition(tx, r, w, actor, item, parts, body, mobile),
      'release.${parts.last}',
    );
  if (!mobile &&
      isProject &&
      parts.length == 4 &&
      parts.last == 'releases' &&
      r.method == 'POST') {
    final record = draft(w, item, body, actor);
    releases.add(record);
    return save(view(record), 'release.created');
  }
  if (!mobile && !isProject && parts.length == 3 && r.method == 'PATCH') {
    check(
      r.headers['if-match'] == '${item['revision']}',
      409,
      'STALE_REVISION',
    );
    final record = draft(
      w,
      lookup(projects, 'id', item['projectId'])!,
      body,
      actor,
      item,
    );
    releases[releases.indexOf(item)] = record;
    return save(view(record), 'release.updated');
  }
  void revision() {
    check(r.method == 'PATCH', 405, 'METHOD');
    check(
      r.headers['if-match'] == '${item['revision']}',
      409,
      'STALE_REVISION',
    );
    item['revision']++;
  }

  if (isProject && parts.length == 5 && parts[3] == 'listing') {
    final fields = item['listing'][Uri.decodeComponent(parts.last)];
    check(fields != null, 404, 'NOT_FOUND');
    Json listing() => {
      'locale': parts.last,
      'revision': item['revision'],
      for (final key in ['title', 'description', 'summary', 'notes'])
        key: fields[key] ?? '',
    };
    if (get) return jsonResponse(listing());
    revision();
    check(body.isNotEmpty);
    for (final e in body.entries) {
      check(
        ['summary', 'description', 'notes'].contains(e.key) &&
            e.value is String &&
            e.value.length <= 4000,
      );
      fields[e.key] = e.value;
    }
    return save(listing(), 'listing.updated');
  }
  if (!isProject && parts.length == 4 && parts.last == 'notes') {
    revision();
    check(
      item['operationId'] == null &&
          body.length == 1 &&
          body['notes'] is String &&
          body['notes'].length <= 3000,
    );
    item.remove('plan');

    item['notes'] = body['notes'];
    for (final target in item['targets']) {
      target.addAll({'state': 'DRAFT', 'note': '', 'updatedAt': now()});
    }
    return save(view(item), 'release.updated');
  }
  throw Problem(404, 'NOT_FOUND');
}
