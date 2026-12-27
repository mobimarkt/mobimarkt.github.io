part of 'service.dart';

const storeIds = [
  'GOOGLE_PLAY',
  'APPLE_APP_STORE',
  'SAMSUNG_GALAXY',
  'HUAWEI_APPGALLERY',
  'XIAOMI_GETAPPS',
  'OPPO_APP_MARKET',
  'VIVO_APP_STORE',
  'HONOR_APP_MARKET',
];
List<String> channels(String store) => switch (store) {
  'GOOGLE_PLAY' => ['internal', 'closed', 'open', 'production'],
  'APPLE_APP_STORE' => ['internal', 'external', 'production'],
  _ => ['beta', 'production'],
};
List<String> formats(String store) => switch (store) {
  'APPLE_APP_STORE' => ['IPA'],
  'GOOGLE_PLAY' || 'SAMSUNG_GALAXY' || 'HUAWEI_APPGALLERY' => ['APK', 'AAB'],
  _ => ['APK'],
};
Json? lookup(List? rows, String key, dynamic value) =>
    rows?.where((v) => v[key] == value).firstOrNull as Json?;
bool canSubmit(Json actor) =>
    ['OWNER', 'RELEASE_MANAGER'].contains(actor['role']);
String stableHash(dynamic data) {
  dynamic sorted(dynamic value) {
    if (value is Map)
      return {for (final k in value.keys.toList()..sort()) k: sorted(value[k])};
    if (value is List) return value.map(sorted).toList();
    return value;
  }

  return 'sha256:${hash(jsonEncode(sorted(data)))}';
}

String snapshot(Json w, Json release) {
  final pid = release['projectId'];
  final project = lookup(w['projects'], 'id', pid);
  return stableHash([
    project,
    w['connections'],
    w['separateApproval'],
    pick(release, ['id', 'revision', 'version', 'notes', 'sourceCommit']),
    for (final t in release['targets'])
      [
        pick(t, ['id', 'store', 'track', 'buildId']),
        lookup(w['files'], 'id', t['buildId']),
      ],
    for (final a in w['assignments'] ?? [])
      if (a['projectId'] == pid) a,
  ]);
}

bool validPlan(Json w, Json release, {bool approved = false}) {
  final plan = release['plan'];
  return plan != null &&
      plan['hash'] != null &&
      DateTime.tryParse(plan['expiresAt'] ?? '')?.isAfter(DateTime.now()) ==
          true &&
      plan['snapshotHash'] == snapshot(w, release) &&
      (!approved || plan['approval']?['hash'] == plan['hash']);
}

Json draft(Json w, Json project, Json body, Json actor, [Json? old]) {
  final version = field(body, 'version', 80);
  final notes = body['notes'] ?? '', source = body['sourceCommit'] ?? '';
  check(
    notes is String &&
        notes.length <= 8000 &&
        source is String &&
        RegExp(r'^(?:[A-Fa-f0-9]{7,64})?$').hasMatch(source),
  );
  check(old?['operationId'] == null, 409, 'RELEASE_LOCKED');
  check(
    !w['releases'].any(
      (r) =>
          r['projectId'] == project['id'] &&
          r['id'] != old?['id'] &&
          r['version'] == version,
    ),
    409,
    'DUPLICATE_VERSION',
  );
  final targets = <Json>[];
  final seen = <String>{};
  final requested = body['targets'];
  check(
    requested == null ||
        requested is List && requested.isNotEmpty && requested.length <= 8,
  );
  for (final entry
      in requested ??
          [
            for (final store in project['storeApps'].keys) {'store': store},
          ]) {
    final store = field(entry, 'store'), track = entry['track'] ?? 'review';
    check(
      storeIds.contains(store) &&
          seen.add(store) &&
          (track == 'review' || channels(store).contains(track)),
      422,
      'INVALID_TARGET',
    );
    final build = requested == null && w['demo'] == true
        ? (w['files'] as List)
              .where(
                (f) =>
                    f['projectId'] == project['id'] &&
                    f['inspection'] == 'DEMO_FIXTURE' &&
                    formats(store).contains(f['format']),
              )
              .firstOrNull
        : lookup(w['files'], 'id', entry['buildId']);
    if (requested != null)
      check(
        build != null &&
            build['projectId'] == project['id'] &&
            build['kind'] == 'build',
        422,
        'BUILD_NOT_FOUND',
      );
    targets.add({
      'id': lookup(old?['targets'], 'store', store)?['id'] ?? id(),
      'store': store,
      'track': track,
      'buildId': build?['id'] ?? '',
      'state': 'DRAFT',
      'note': '',
      'updatedAt': now(),
      'attempts': 0,
    });
  }
  return {
    'id': old?['id'] ?? id(),
    'projectId': project['id'],
    'version': version,
    'notes': notes,
    'sourceCommit': source,
    'revision': (old?['revision'] ?? 0) + 1,
    'createdAt': old?['createdAt'] ?? now(),
    'createdBy': old?['createdBy'] ?? actor['subject'],
    'targets': targets,
  };
}

Json preflight(Json w, Json release) {
  final p = lookup(w['projects'], 'id', release['projectId'])!;
  final demo = w['demo'] == true;
  final targets = <Json>[];
  for (final t in release['targets']) {
    final store = t['store'];
    final build = lookup(w['files'], 'id', t['buildId']);
    final expected = p[store == 'APPLE_APP_STORE' ? 'ios' : 'android'];
    final connection = lookup(w['connections'], 'store', store);
    final mapped = p['storeApps'][store] ?? '';
    final issues = [
      if (connection == null) 'Set up a workspace connection.',
      if (expected == null || expected == '')
        'Set the package or bundle identifier.',
      if (build == null ||
          build['projectId'] != p['id'] ||
          !formats(store).contains(build['format']))
        'Choose a matching project build.',
      if ((build?['identifier'] ?? '') != '' &&
          build!['identifier'] != expected)
        'Build identifier mismatch.',
      if (!demo && build?['inspection'] != 'VERIFIED')
        'Verify the build signature and identifier.',
      if ((p['listing'][p['locale']]?['title'] ?? '').isEmpty)
        'Enter a title in the default locale.',
      if (!demo) 'Live submission disabled pending connector certification.',
    ];
    final manual = [
      if (mapped == '') 'Map the app ID in the official console.',
    ];
    final diff = <Json>[];
    for (final locale in p['listing'].keys) {
      final fields = p['listing'][locale] as Map;
      final overrides = p['overrides']?['$store/$locale'] ?? {};
      for (final key in {...fields.keys, ...overrides.keys}) {
        final custom = overrides.containsKey(key);
        if (custom || (fields[key] ?? '') != '')
          diff.add({
            'locale': locale,
            'field': key,
            'value': custom ? overrides[key] : fields[key],
            'source': custom ? 'Store override' : 'Shared',
          });
      }
    }
    targets.add({
      'store': store,
      'buildId': t['buildId'],
      'track': t['track'],
      'appId': mapped,
      'account': connection?['label'] ?? '',
      'build': build?['name'] ?? '',
      'sha256': build?['sha256'] ?? '',
      'issues': issues,
      'manual': manual,
      'diff': diff,
      'operations': demo
          ? [
              'Simulate upload',
              'Simulate listing and media changes',
              'Simulate review submission',
            ]
          : [],
    });
    t['state'] = issues.isEmpty && manual.isEmpty
        ? 'READY_FOR_APPROVAL'
        : 'BLOCKED';
    t['note'] = [...issues, ...manual].join(' ');
  }
  final snap = snapshot(w, release);
  return {
    'id': id(),
    'snapshotHash': snap,
    'hash': stableHash([snap, targets]),
    'createdAt': now(),
    'expiresAt': DateTime.now()
        .toUtc()
        .add(const Duration(minutes: 30))
        .toIso8601String(),
    'targets': targets,
  };
}

Future<Json> transition(
  TxSession tx,
  Request req,
  Json w,
  Json actor,
  Json release,
  List<String> parts,
  Json body,
  bool mobile,
) async {
  final action = parts.last, plan = release['plan'];
  final approve = action == 'approve';
  final submit = action == 'submit' || action == 'deploy';
  final uid = release['id'];
  check(
    req.method == 'POST' &&
        (parts.length == 4 ||
            parts.length == 6 &&
                ((approve && parts[3] == 'plans') ||
                    parts[3] == 'targets' &&
                        ['retry', 'cancel', 'manual'].contains(action))),
    404,
    'NOT_FOUND',
  );
  check(!mobile || submit && action == 'submit', 403, 'FORBIDDEN');
  if (action == 'preflight') {
    check(
      ['ADMIN', 'OWNER', 'DEVELOPER'].contains(actor['role']),
      403,
      'FORBIDDEN',
    );
    check(
      release['operationId'] == null && release['targets'].isNotEmpty,
      409,
      'CHECK_TARGETS',
    );
    return release['plan'] = preflight(w, release);
  }
  check(canSubmit(actor), 403, 'FORBIDDEN');
  final List targets = release['targets'];
  if (approve) {
    check(
      validPlan(w, release) &&
          plan['approval'] == null &&
          release['operationId'] == null &&
          plan['id'] == (parts.length == 6 ? parts[4] : body['planId']) &&
          plan['hash'] == body['planHash'],
      409,
      'PLAN_STALE',
    );
    check(
      w['separateApproval'] != true || actor['subject'] != release['createdBy'],
      403,
      'SEPARATE_APPROVER',
    );
    check(
      targets.any((t) => t['state'] == 'READY_FOR_APPROVAL'),
      422,
      'PREFLIGHT_BLOCKED',
    );
    plan['approval'] = {'by': actor['name'], 'at': now(), 'hash': plan['hash']};
    for (final t in targets) {
      if (t['state'] == 'READY_FOR_APPROVAL') t['state'] = 'APPROVED';
    }
    return plan;
  }
  if (submit) {
    final key = req.headers['idempotency-key'] ?? '';
    check(
      RegExp(r'^[a-zA-Z0-9._:-]{8,128}$').hasMatch(key),
      400,
      'IDEMPOTENCY_KEY',
    );
    final scope = [w['id'], actor['subject'], 'deploy:$uid', key];
    final digest = stableHash(body);
    final prior = await sql(
      tx,
      r'SELECT request_hash,response FROM idempotency WHERE org_id=$1 AND actor=$2 AND operation=$3 AND key=$4',
      scope,
    );
    if (prior.isNotEmpty) {
      check(prior.first[0] == digest, 409, 'KEY_REUSED');
      return prior.first[1] as Json;
    }
    check(
      w['demo'] == true &&
          validPlan(w, release, approved: true) &&
          plan['id'] == body['planId'] &&
          plan['hash'] == body['planHash'] &&
          release['operationId'] == null,
      409,
      'PLAN_STALE',
    );
    final ids = body['targetIds'];
    check(
      ids is List &&
          ids.isNotEmpty &&
          ids.toSet().length == ids.length &&
          ids.every((v) => lookup(targets, 'id', v)?['state'] == 'APPROVED'),
      422,
      'INVALID_TARGET',
    );
    check(
      ids.length == targets.length ||
          body[mobile ? 'acknowledgeExcluded' : 'partial'] == true,
      422,
      'ACKNOWLEDGE_EXCLUDED',
    );
    release['operationId'] = id();
    release['submittedBy'] = actor['subject'];
    if (actor['clientId'] != null)
      release['submittedViaClient'] = actor['clientId'];
    if (mobile) release['submittedViaMobile'] = actor['grantId'];
    for (final t in targets) {
      if (!ids.contains(t['id'])) continue;
      t['state'] = 'QUEUED';
      t['updatedAt'] = now();
      await sql(
        tx,
        r"INSERT INTO deployment_jobs(id,org_id,release_id,target_id,state) VALUES($1,$2,$3,$4,'QUEUED')",
        [id(), w['id'], uid, t['id']],
      );
    }
    final response = {
      'releaseId': uid,
      'operationId': release['operationId'],
      'status': 'QUEUED',
    };
    await sql(
      tx,
      r'INSERT INTO idempotency(org_id,actor,operation,key,request_hash,response) VALUES($1,$2,$3,$4,$5,$6)',
      [...scope, digest, response],
    );
    return response;
  }
  check(parts.length == 6 && parts[3] == 'targets', 404, 'NOT_FOUND');
  final t = lookup(targets, 'id', parts[4]);
  if (t == null) throw Problem(404, 'NOT_FOUND');
  if (action == 'manual') {
    check(
      ['BLOCKED', 'MANUAL_ACTION_REQUIRED'].contains(t['state']),
      409,
      'NO_MANUAL_ACTION',
    );
    t['note'] = field(body, 'note', 2000);
  } else {
    final retry = action == 'retry';
    check(
      retry
          ? w['demo'] == true &&
                t['state'] == 'RETRY_WAIT' &&
                validPlan(w, release, approved: true)
          : t['state'] == 'QUEUED',
      409,
      'JOB_CHANGED',
    );
    final result = await sql(
      tx,
      r'UPDATE deployment_jobs SET state=$1,next_run=now() WHERE org_id=$2 AND release_id=$3 AND target_id=$4 AND state=$5 RETURNING id',
      [
        retry ? 'QUEUED' : 'DONE',
        w['id'],
        uid,
        t['id'],
        retry ? 'DONE' : 'QUEUED',
      ],
    );
    check(result.isNotEmpty, 409, 'JOB_CHANGED');
    t['state'] = retry ? 'QUEUED' : 'CANCELED';
  }
  t['updatedAt'] = now();
  return t;
}

// The job and workspace change commit together. A crash rolls back the claim.
Future<bool> processNext(Pool db, bool demo) => db.runTx((tx) async {
  final jobs = await sql(
    tx,
    r"""SELECT j.id,j.release_id,j.target_id,j.attempts,w.data FROM deployment_jobs j JOIN workspaces w ON w.id=j.org_id
 WHERE (w.data->>'demo')::boolean=$1 AND ((j.state='QUEUED' AND j.next_run<=now()) OR (j.state='RUNNING' AND j.lease_until<now()))
 ORDER BY j.next_run LIMIT 1 FOR UPDATE OF w,j SKIP LOCKED""",
    [demo],
  );
  if (jobs.isEmpty) return false;
  final job = jobs.first, w = job[4] as Json;
  final release = lookup(w['releases'], 'id', job[1])!;
  final t = lookup(release['targets'], 'id', job[2])!;
  final actor = lookup(w['members'], 'subject', release['submittedBy']);
  final grant = release['submittedViaMobile'];
  final clientId = release['submittedViaClient'];
  final client = lookup(w['apiClients'], 'id', clientId);
  final permitted =
      actor != null &&
      (clientId == null ||
          (client != null &&
              client['by'] == actor['subject'] &&
              client['projectId'] == release['projectId'] &&
              client['scopes'].contains('submit') &&
              DateTime.parse(client['expiresAt']).isAfter(DateTime.now()))) &&
      canSubmit(actor) &&
      validPlan(w, release, approved: true) &&
      (grant == null ||
          (await sql(
            tx,
            r'SELECT id FROM mobile_grants WHERE id=$1 AND subject=$2 AND org_id=$3 AND expires>now() AND revoked_at IS NULL',
            [grant, actor['subject'], w['id']],
          )).isNotEmpty);
  final state = switch (t['store']) {
    _ when !permitted => 'BLOCKED',
    _ when !demo => 'MANUAL_ACTION_REQUIRED',
    'SAMSUNG_GALAXY' when job[3] == 0 => 'RETRY_WAIT',
    'OPPO_APP_MARKET' => 'MANUAL_ACTION_REQUIRED',
    _ => 'DEMO_SIMULATED',
  };
  if (t['state'] != 'CANCELED')
    t.addAll({
      'state': state,
      'note': demo
          ? 'Simulation only · $state'
          : 'Official console action required',
      'attempts': (job[3] as int) + 1,
      'updatedAt': now(),
    });
  await sql(
    tx,
    r"UPDATE deployment_jobs SET state='DONE',attempts=attempts+1,fence=fence+1,lease_until=NULL WHERE id=$1",
    [job[0]],
  );
  await sql(tx, r'UPDATE workspaces SET data=$1 WHERE id=$2', [w, w['id']]);
  await sql(tx, r'INSERT INTO audit_events(id,org_id,data) VALUES($1,$2,$3)', [
    id(),
    w['id'],
    {'at': now(), 'action': 'worker.$state', 'target': job[2]},
  ]);
  return true;
});
