import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'dart:isolate';

import 'package:image/image.dart' as img;
import 'package:archive/archive_io.dart' as archive;
import 'package:aws_s3_api/s3-2006-03-01.dart' as s3;
import 'package:aws_kms_api/kms-2014-11-01.dart' as kms;

import 'dart:typed_data';

import 'package:crypto/crypto.dart';
import 'package:http/http.dart' as http;
import 'package:jose/jose.dart';
import 'package:postgres/postgres.dart';
import 'package:shelf/shelf.dart';
import 'package:shelf_static/shelf_static.dart';
import 'package:uuid/uuid.dart';

part 'auth.dart';
part 'billing.dart';
part 'releases.dart';
part 'projects.dart';
part 'inventory.dart';
part 'media.dart';
part 'studio.dart';
part 'inspection.dart';
part 'automation.dart';
part 'workspace.dart';

Json catalogFile(String name) => jsonDecode(
  File(
    '${Platform.environment['MOBIMARKT_CATALOG_DIR'] ?? '../client/assets'}/$name.json',
  ).readAsStringSync(),
);
final products = catalogFile('catalog');
final mediaCatalog = catalogFile('media');
final productStores = <String, Json>{
  for (final pair in products['stores'])
    pair[0]['store']['id']: pair[0]['store'],
};

typedef Json = Map<String, dynamic>;
String hash(String value) => sha256.convert(utf8.encode(value)).toString();
String id() => const Uuid().v4();
String now() => DateTime.now().toUtc().toIso8601String();
String randomToken() {
  final random = Random.secure();
  return base64Url
      .encode(List.generate(32, (_) => random.nextInt(256)))
      .replaceAll('=', '');
}

class Problem implements Exception {
  final int status;
  final String code;
  Problem(this.status, this.code);
}

void check(
  bool condition, [
  int status = 400,
  String code = 'INVALID_REQUEST',
]) {
  if (!condition) throw Problem(status, code);
}

Response jsonResponse(Object value, [int status = 200]) => Response(
  status,
  body: jsonEncode(value),
  headers: {
    'content-type': 'application/json; charset=utf-8',
    'cache-control': 'no-store',
  },
);
Future<void> limit(
  Session db,
  String bucket,
  int maximum, [
  int seconds = 60,
]) async {
  final rows = await sql(
    db,
    r'''INSERT INTO rate_limits VALUES($1,1,now()+($2::int * interval '1 second'))
 ON CONFLICT(key) DO UPDATE SET count=CASE WHEN rate_limits.reset<now() THEN 1 ELSE rate_limits.count+1 END,
 reset=CASE WHEN rate_limits.reset<now() THEN EXCLUDED.reset ELSE rate_limits.reset END RETURNING count''',
    [hash(bucket), seconds],
  );
  check((rows.single[0] as int) <= maximum, 429, 'RATE_LIMITED');
}

Future<Result> sql(Session db, String query, [List args = const []]) =>
    db.execute(query, parameters: args);
Future<void> migrate(Pool db) => db.runTx((tx) async {
  await sql(tx, 'SELECT pg_advisory_xact_lock(946120771)');
  await sql(
    tx,
    'CREATE TABLE IF NOT EXISTS mobimarkt_schema_history(version integer PRIMARY KEY,resource text NOT NULL UNIQUE,checksum text NOT NULL,applied_at timestamptz NOT NULL DEFAULT now())',
  );

  const files = [
    '001_initial.sql',
    'mobile.sql',
    '002_console_features.sql',
    '003_web_sessions.sql',
    '004_console_accounts.sql',
    '005_registration_profiles.sql',
  ];
  // Preserve migration checksums across product renames. Only adopt a ledger
  // from this schema if it starts with the same migration and checksum.
  if ((await sql(
    tx,
    'SELECT 1 FROM mobimarkt_schema_history LIMIT 1',
  )).isEmpty) {
    final candidates = await sql(
      tx,
      r"""SELECT table_name FROM information_schema.tables
    WHERE table_schema=current_schema() AND table_type='BASE TABLE'
    AND table_name ~ '^[a-z0-9_]+_schema_history$'
    AND table_name <> 'mobimarkt_schema_history'""",
    );
    for (final entry in candidates) {
      final table = entry[0] as String;
      if (!RegExp(r'^[a-z0-9_]+$').hasMatch(table)) continue;
      final first = await sql(tx, 'SELECT to_jsonb(h) FROM "$table" h LIMIT 1');
      if (first.isEmpty ||
          !(first.single[0] as Json).keys.toSet().containsAll({
            'resource',
            'version',
            'checksum',
            'applied_at',
          }))
        continue;
      final marker = await sql(
        tx,
        'SELECT resource,checksum FROM "$table" WHERE version=1',
      );
      if (marker.isEmpty || marker.first[0] != files.first) continue;
      final source = await File('sql/${files.first}').readAsString();
      if (marker.first[1] != hash(source.replaceAll('\r\n', '\n')))
        throw StateError('Previous migration checksum mismatch');
      await sql(
        tx,
        'INSERT INTO mobimarkt_schema_history(version,resource,checksum,applied_at) SELECT version,resource,checksum,applied_at FROM "$table"',
      );
    }
  }
  final rows = await sql(
    tx,
    'SELECT version,resource,checksum FROM mobimarkt_schema_history ORDER BY version',
  );
  if (rows.length > files.length) throw StateError('Unsupported schema');
  for (final (i, file) in files.indexed) {
    final source = (await File(
      'sql/$file',
    ).readAsString()).replaceAll('\r\n', '\n');
    final checksum = hash(source);
    if (i < rows.length) {
      final row = rows[i];
      if (row[0] != i + 1 || row[1] != file || row[2] != checksum)
        throw StateError('Migration mismatch: $file');
      continue;
    }
    for (final part in source.split(';')) {
      if (part.trim().isNotEmpty) await sql(tx, part);
    }
    await sql(
      tx,
      r'INSERT INTO mobimarkt_schema_history(version,resource,checksum) VALUES ($1,$2,$3)',
      [i + 1, file, checksum],
    );
  }
});
String cookie(Request r, String name) =>
    (r.headers['cookie'] ?? '')
        .split(';')
        .map((e) => e.trim())
        .where((e) => e.startsWith('$name='))
        .firstOrNull
        ?.substring(name.length + 1) ??
    '';
String field(Json data, String key, [int max = 100]) {
  final v = data[key];
  check(v is String && v.trim().isNotEmpty && v.length <= max);
  return v.trim();
}

Future<Json> readBody(Request r) async {
  final bytes = <int>[];
  await for (final chunk in r.read()) {
    check(
      bytes.length + chunk.length <=
          (r.url.path.contains('/inventory/') || r.url.path.endsWith('/planner')
              ? 4194304
              : 65536),
      413,
      'TOO_LARGE',
    );
    bytes.addAll(chunk);
  }
  if (bytes.isEmpty) return {};
  final text = utf8.decode(bytes);
  if (r.headers['content-type']?.startsWith(
        'application/x-www-form-urlencoded',
      ) ==
      true)
    return Uri.splitQueryString(text);
  final value = jsonDecode(text);
  check(value is Json);
  return value;
}

class Service {
  final Pool db;
  final String origin;
  final bool demo;
  final Identity identity;
  final Billing billing;
  final String web;
  late final Handler files = createStaticHandler(
    web,
    defaultDocument: 'index.html',
  );
  Service(
    this.db,
    this.origin,
    this.demo, {
    this.web = '../client/build/web',
    Map<String, String> env = const {},
  }) : billing = Billing(origin, demo, env),
       identity = Identity(origin, env) {
    final url = Uri.parse(origin);
    if (url.origin != origin ||
        url.userInfo.isNotEmpty ||
        !demo && url.scheme != 'https' ||
        demo && !['localhost', '127.0.0.1', '10.0.2.2'].contains(url.host))
      throw StateError('Invalid console origin');
  }
  Future<Response> handle(Request r) async {
    try {
      final path = '/${r.url.path}';
      if (path == '/api/console/pricing' && r.method == 'GET')
        return jsonResponse(billing.pricing);
      if (path == '/api/webhooks/stripe') return await billing.webhook(db, r);
      if (path == '/healthz' || path == '/readyz') {
        if (path == '/readyz') {
          await db.execute('SELECT 1');
          check(File('$web/index.html').existsSync(), 503, 'WEB_MISSING');
        }
        return jsonResponse({
          'status': 'ok',
          'service': 'mobimarkt-dart',
          'demo': demo,
        });
      }
      if (!path.startsWith('/api/') && !path.startsWith('/auth/')) {
        if (path.startsWith('/w/') ||
            [
              '/about',
              '/pricing',
              '/mobile',
              '/docs',
              '/status',
              '/demo',
              '/',
              '/workspace',
              '/mobile/connect',
              '/register',
              '/sign-in',
            ].contains(path)) {
          return Response.ok(
            File('$web/index.html').openRead(),
            headers: {
              'content-type': 'text/html; charset=utf-8',
              'cache-control': 'no-store',
              'x-frame-options': 'DENY',
              'referrer-policy': 'same-origin',
              'content-security-policy': "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; worker-src 'self' blob:; frame-ancestors 'none'; base-uri 'self'; form-action 'self'",
            },
          );
        }
        return await files(r);
      }
      if (path == '/api/console/media-catalog' && r.method == 'GET')
        return jsonResponse(mediaCatalog);
      if (path == '/api/mobile/v1/health' && r.method == 'GET')
        return jsonResponse({
          'status': 'ok',
          'service': 'mobimarkt-dart',
          'demo': demo,
        });
      final devicePath = path.startsWith('/api/mobile/v1/workspaces/');
      final mobile =
          !devicePath &&
          path.startsWith('/api/mobile/v1/') &&
          !path.endsWith('/pair/confirm');
      final cli = RegExp(r'^/api/v1/organizations/([a-z0-9-]+)(/.*)$')
          .firstMatch(path);
      final apiToken =
          r.headers['authorization']?.startsWith('Bearer md_') == true;
      if (!mobile && !(apiToken && cli != null) && r.method != 'GET')
        check(r.headers['origin'] == origin, 403, 'ORIGIN');
      final peer =
          (r.context['shelf.io.connection_info'] as HttpConnectionInfo?)
              ?.remoteAddress
              .address ??
          'local';
      if (r.method == 'POST') {
        switch (path) {
          case '/auth/start':
          case '/auth/demo':
            await limit(db, '$path:$peer', 30);
          case '/api/mobile/v1/pair/start':
            await limit(db, '$path:$peer', 16);
          case '/api/mobile/v1/pair/poll':
            await limit(db, '$path:$peer', 150);
          case '/api/mobile/v1/pair/confirm':
            if (cookie(r, 'mobimarkt_session').isNotEmpty)
              await limit(
                db,
                '$path:$peer:${cookie(r, 'mobimarkt_session')}',
                12,
                300,
              );
        }
      }
      final attachment = RegExp(
        r'^/api/(?:console/workspaces|v1/organizations)/[a-z0-9-]+/(projects/[a-f0-9-]+/files|files/[a-f0-9-]+/content)$',
      ).hasMatch(path);
      final body = attachment ? <String, dynamic>{} : await readBody(r);
      final sessionHash = hash(cookie(r, 'mobimarkt_session'));
      if (path.startsWith('/auth/'))
        return await auth(r, path, body, sessionHash);
      return await db.runTx((tx) async {
        if (mobile)
          return await device(
            tx,
            r,
            path.substring('/api/mobile/v1'.length),
            body,
          );
        if (cli != null && apiToken) return automation(tx, r, cli, body, demo);
        final users = await sql(
          tx,
          r'SELECT s.subject,s.name,s.email,a.profile FROM sessions s LEFT JOIN console_accounts a ON a.subject=s.subject WHERE s.token_hash=$1 AND s.expires>now() AND s.demo=$2 AND (s.demo OR s.mfa_at IS NOT NULL)',
          [sessionHash, demo],
        );
        if (path == '/api/console/session' && r.method == 'GET') {
          final spaces = users.isEmpty
              ? []
              : await sql(
                  tx,
                  r"""SELECT data FROM workspaces WHERE (data->>'demo')::boolean=$1 AND EXISTS(SELECT 1 FROM jsonb_array_elements(data->'members') m WHERE m->>'subject'=$2) ORDER BY slug LIMIT 50""",
                  [demo, users.first[0]],
                );
          return jsonResponse({
            if (users.isNotEmpty) ...{
              'name': users.first[1],
              'email': users.first[2],
              'profile': users.first[3],
            },
            'demoAvailable': demo,
            'oidcAvailable': !demo && identity.enabled,
            'workspaces': [
              for (final row in spaces) pick(row[0], ['id', 'name', 'slug']),
            ],
          });
        }
        check(users.isNotEmpty, 401, 'SIGN_IN');
        final subject = users.first[0] as String;
        if (path == '/api/mobile/v1/pair/confirm' && r.method == 'POST') {
          final w = await load(tx, field(body, 'workspaceId'), true);
          membership(w, subject, demo);
          final code = field(
            body,
            'userCode',
          ).replaceAll('-', '').toUpperCase();
          final changed = await sql(
            tx,
            r'UPDATE mobile_pairs SET subject=$1, org_id=$2, confirmed_at=now() WHERE code_hash=$3 AND expires>now() AND subject IS NULL RETURNING proof_hash',
            [subject, w['id'], hash(code)],
          );
          check(changed.isNotEmpty, 400, 'INVALID_CODE');
          return jsonResponse({'status': 'confirmed'});
        }
        if (devicePath) return devices(tx, subject, path, r, demo);
        if (path == '/api/console/workspaces' && r.method == 'POST') {
          await limit(tx, 'create-workspace:$subject', 10, 3600);
          final created = createWorkspace(
            field(body, 'name'),
            subject,
            users.first[1] as String,
            demo,
          );
          await sql(
            tx,
            r'INSERT INTO workspaces(id,slug,data) VALUES($1,$2,$3)',
            [created['id'], created['slug'], created],
          );
          return jsonResponse(pick(created, ['id', 'slug', 'name']));
        }
        final match =
            cli ??
            RegExp(r'^/api/console/workspaces/([a-z0-9-]+)(/.*)?$')
                .firstMatch(path);
        check(match != null, 404, 'NOT_FOUND');
        if (r.method != 'GET') await limit(tx, 'console:$sessionHash', 120);
        final w = await load(tx, match![1]!, false);
        if (match[2]?.startsWith('/billing') == true)
          return billing.account(
            tx,
            w,
            membership(w, subject, demo),
            users.first[2] as String,
            match[2]!,
            r,
            body,
          );
        if (attachment)
          return media(tx, r, w, membership(w, subject, demo), match[2]!);
        return workspace(
          tx,
          r,
          match[2] ?? '/',
          body,
          w,
          membership(w, subject, demo),
          false,
        );
      });
    } on Problem catch (e) {
      return jsonResponse({
        'error': {'code': e.code, 'message': e.code.replaceAll('_', ' ')},
      }, e.status);
    } on FormatException {
      return jsonResponse({
        'error': {'message': 'Invalid input'},
      }, 400);
    } catch (e, st) {
      stderr.writeln(
        'Request failed: ${e.runtimeType} ${st.toString().split('\n').take(3).join()}',
      );
      return jsonResponse({
        'error': {'message': 'Request failed'},
      }, 500);
    }
  }

  Future<Response> device(
    TxSession tx,
    Request r,
    String path,
    Json body,
  ) async {
    if (path == '/pair/start' && r.method == 'POST') {
      final proof = randomToken(),
          code = randomToken()
              .substring(0, 10)
              .toUpperCase()
              .replaceAll('-', 'X')
              .replaceAll('_', 'Z');
      await sql(tx, "DELETE FROM mobile_pairs WHERE expires<now()");
      check(
        ((await sql(tx, 'SELECT count(*) FROM mobile_pairs')).first[0] as int) <
            200,
        429,
        'RATE_LIMITED',
      );
      await sql(
        tx,
        r"""INSERT INTO mobile_pairs(proof_hash,code_hash,device_name,expires) VALUES($1,$2,$3,now()+interval '10 minutes')""",
        [hash(proof), hash(code), field(body, 'deviceName', 80)],
      );
      return jsonResponse({
        'deviceCode': proof,
        'userCode': code,
        'interval': 4,
        'expiresIn': 600,
        'verificationUri': '$origin/mobile/connect',
      });
    }
    if (path == '/pair/poll' && r.method == 'POST') {
      final proof = hash(field(body, 'deviceCode'));
      final rows = await sql(
        tx,
        r"""UPDATE mobile_pairs SET next_poll=now()+interval '4 seconds' WHERE proof_hash=$1 AND expires>now() AND next_poll<=now() RETURNING org_id,subject,device_name""",
        [proof],
      );
      if (rows.isEmpty)
        return jsonResponse({
          'error': {'code': 'SLOW_DOWN', 'message': 'Wait before polling'},
        }, 429);
      final row = rows.first;
      if (row[1] == null)
        return jsonResponse({
          'error': {'code': 'APPROVAL_PENDING', 'message': 'Pending'},
        }, 409);
      membership(
        await load(tx, row[0] as String, true),
        row[1] as String,
        demo,
      );
      final token = 'mb_${randomToken()}';
      await sql(
        tx,
        r"""INSERT INTO mobile_grants(id,token_hash,org_id,subject,device_name,expires) VALUES($1,$2,$3,$4,$5,now()+interval '8 hours')""",
        [id(), hash(token), ...row],
      );
      await sql(tx, r'DELETE FROM mobile_pairs WHERE proof_hash=$1', [proof]);
      return jsonResponse({'accessToken': token, 'expiresIn': 28800});
    }
    final header = r.headers['authorization'] ?? '';
    check(header.startsWith('Bearer mb_'), 401, 'UNAUTHORIZED');
    final token = hash(header.substring(7));
    final rows = await sql(
      tx,
      r'SELECT org_id,subject,id FROM mobile_grants WHERE token_hash=$1 AND expires>now() AND revoked_at IS NULL FOR UPDATE',
      [token],
    );
    check(rows.isNotEmpty, 401, 'UNAUTHORIZED');
    if (path == '/session' && r.method == 'DELETE') {
      await sql(
        tx,
        r'UPDATE mobile_grants SET revoked_at=now() WHERE token_hash=$1',
        [token],
      );
      return jsonResponse({'status': 'revoked'});
    }
    await limit(tx, 'mobile-grant:${rows.first[2]}', 240);
    final w = await load(tx, rows.first[0] as String, true);
    return workspace(tx, r, path, body, w, {
      ...membership(w, rows.first[1] as String, demo),
      'grantId': rows.first[2],
    }, true);
  }
}
