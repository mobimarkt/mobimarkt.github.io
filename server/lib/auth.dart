part of 'service.dart';

Json registrationProfile(Json input) {
  final type = field(input, 'accountType');
  check(['company', 'individual'].contains(type));
  final email = field(input, 'email', 320).toLowerCase();
  check(email.contains('@'));
  return {
    'accountType': type,
    'fullName': field(input, 'fullName'),
    if (type == 'company') 'company': field(input, 'company', 160),
    'emailHash': hash(email),
  };
}

class Identity {
  final String origin, issuer, client, secret;
  Identity(this.origin, Map<String, String> env)
    : issuer = env['OIDC_ISSUER'] ?? '',
      client = env['OIDC_CLIENT_ID'] ?? 'mobimarkt',
      secret = env['OIDC_CLIENT_SECRET'] ?? '';
  bool get enabled =>
      issuer.startsWith('https://') && secret.isNotEmpty && client.isNotEmpty;
  Future<Json> fetch(String url, [Map<String, String>? body]) async {
    final uri = Uri.parse(url);
    check(uri.origin == Uri.parse(issuer).origin, 502, 'INVALID_ISSUER');
    final req = http.Request(body == null ? 'GET' : 'POST', uri)
      ..followRedirects = false;
    if (body != null) req.bodyFields = body;
    final res = await req
        .send()
        .then(http.Response.fromStream)
        .timeout(const Duration(seconds: 15));
    check(res.statusCode == 200, 502, 'IDENTITY_PROVIDER');
    return jsonDecode(utf8.decode(res.bodyBytes));
  }

  Future<Json> configuration() async {
    final doc = await fetch('$issuer/.well-known/openid-configuration');
    check(
      doc['issuer'] == issuer &&
          Uri.parse(doc['authorization_endpoint']).origin ==
              Uri.parse(issuer).origin,
      502,
      'INVALID_ISSUER',
    );
    return doc;
  }

  Future<Json> verify(
    String code,
    String nonce,
    String verifier,
    DateTime started,
    bool registration,
  ) async {
    final doc = await configuration();
    final result = await fetch(doc['token_endpoint'], {
      'client_id': client,
      'client_secret': secret,
      'code': code,
      'grant_type': 'authorization_code',
      'redirect_uri': '$origin/auth/callback',
      'code_verifier': verifier,
    });
    final keys = await fetch(doc['jwks_uri']);
    final store = JsonWebKeyStore();
    for (final key in keys['keys']) {
      if (key['kty'] == 'RSA' && (key['use'] ?? 'sig') == 'sig')
        store.addKey(JsonWebKey.fromJson(key));
    }
    final jwt = await JsonWebToken.decodeAndVerify(
      result['id_token'],
      store,
      allowedArguments: ['RS256'],
    );
    final c = jwt.claims.toJson();
    final time = DateTime.now().millisecondsSinceEpoch ~/ 1000;
    final aud = c['aud'] is List ? c['aud'] : [c['aud']];
    check(
      c['iss'] == issuer &&
          aud.contains(client) &&
          (c['azp'] == client || aud.length == 1 && c['azp'] == null) &&
          c['nonce'] == nonce &&
          c['exp'] > time &&
          c['iat'] <= time + 30 &&
          (c['nbf'] ?? 0) <= time + 30 &&
          c['email_verified'] == true,
      401,
      'INVALID_IDENTITY',
    );
    field(c, 'sub', 256);
    field(c, 'email', 320);
    if (registration) return c;
    final amr = c['amr'];
    check(
      amr is List &&
          amr.contains('pwd') &&
          amr.contains('otp') &&
          c['auth_time'] is int &&
          c['auth_time'] >= started.millisecondsSinceEpoch ~/ 1000 - 30 &&
          c['auth_time'] <= time + 30,
      403,
      'MFA_REQUIRED',
    );
    return c;
  }
}

extension Login on Service {
  Response redirect(
    String target,
    String name,
    String value,
    int age,
  ) => Response(
    303,
    headers: {
      'location': target,
      'cache-control': 'no-store',
      'referrer-policy': 'no-referrer',
      'set-cookie':
          '$name=$value; Path=/; HttpOnly; SameSite=Lax; Max-Age=$age${demo ? '' : '; Secure'}',
    },
  );
  Future<Response> auth(
    Request r,
    String path,
    Json body,
    String sessionHash,
  ) async {
    if (path == '/auth/logout' && r.method == 'POST') {
      await sql(db, r'DELETE FROM sessions WHERE token_hash=$1', [sessionHash]);
      return redirect('/', 'mobimarkt_session', '', 0);
    }
    if (path == '/auth/demo' && demo && r.method == 'POST') {
      return login('demo:${id()}', 'Demo operator', '', '/workspace');
    }
    check(identity.enabled && !demo, 404, 'NOT_CONFIGURED');
    if (path == '/auth/start' && r.method == 'POST') {
      final doc = await identity.configuration();
      final state = randomToken(),
          nonce = randomToken(),
          verifier = randomToken();
      final registration = body['action'] == 'register';
      final email = (body['email'] ?? '').toString().trim();
      if (email.isNotEmpty) check(email.length <= 320 && email.contains('@'));
      final profile = registration && body['accountType'] != null
          ? registrationProfile(body)
          : null;
      await sql(
        db,
        r"""INSERT INTO oidc_attempts(state_hash,nonce,verifier,destination,expires,registration,registration_profile) VALUES($1,$2,$3,$4,now()+interval '10 minutes',$5,$6)""",
        [
          hash(state),
          nonce,
          verifier,
          body['continue'] == '/mobile/connect'
              ? '/mobile/connect'
              : '/workspace',
          registration,
          profile,
        ],
      );
      final address = Uri.parse(doc['authorization_endpoint']).replace(
        queryParameters: {
          'client_id': identity.client,
          'response_type': 'code',
          'scope': 'openid profile email',
          'redirect_uri': '$origin/auth/callback',
          'state': state,
          'nonce': nonce,
          if (email.isNotEmpty) 'login_hint': email,
          'prompt': registration ? 'create' : 'login',
          'max_age': '0',
          'code_challenge_method': 'S256',
          'code_challenge': base64Url
              .encode(sha256.convert(utf8.encode(verifier)).bytes)
              .replaceAll('=', ''),
        },
      );
      return redirect(address.toString(), 'mobimarkt_attempt', state, 600);
    }
    check(path == '/auth/callback' && r.method == 'GET');
    final state = r.url.queryParameters['state'];
    check(
      state != null && state == cookie(r, 'mobimarkt_attempt'),
      403,
      'INVALID_STATE',
    );
    final attempts = await sql(
      db,
      r'DELETE FROM oidc_attempts WHERE state_hash=$1 AND expires>now() RETURNING nonce,verifier,destination,started_at,registration,registration_profile',
      [hash(state!)],
    );
    check(attempts.isNotEmpty, 403, 'INVALID_STATE');
    final a = attempts.first;

    final claims = await identity.verify(
      field(r.url.queryParameters, 'code', 4096),
      a[0] as String,
      a[1] as String,
      a[3] as DateTime,
      a[4] == true,
    );
    if (a[4] == true) {
      final subject = '${identity.issuer}|${claims['sub']}';
      final profile = a[5] as Json?;
      if (profile != null) {
        check(
          hash(claims['email'].toLowerCase()) == profile['emailHash'],
          403,
          'PROFILE_MISMATCH',
        );
        await sql(
          db,
          r"""INSERT INTO pending_profiles(subject,profile,expires) SELECT $1,$2,now()+interval '1 day' WHERE NOT EXISTS(SELECT 1 FROM console_accounts WHERE subject=$1) ON CONFLICT(subject) DO UPDATE SET profile=EXCLUDED.profile,expires=EXCLUDED.expires""",
          [subject, profile],
        );
      }
      return redirect(
        '/workspace?notice=registered',
        'mobimarkt_attempt',
        '',
        0,
      );
    }
    return login(
      '${identity.issuer}|${claims['sub']}',
      claims['name'] ?? claims['email'],
      claims['email'],
      a[2] as String,
    );
  }

  Future<Response> login(
    String subject,
    String name,
    String email,
    String destination,
  ) async {
    final token = randomToken();
    await db.runTx((tx) async {
      await sql(tx, 'SELECT pg_advisory_xact_lock(hashtextextended(\$1,1))', [
        subject,
      ]);
      if ((await sql(
        tx,
        r'SELECT home FROM console_accounts WHERE subject=$1',
        [subject],
      )).isEmpty) {
        final pending = await sql(
          tx,
          r'DELETE FROM pending_profiles WHERE subject=$1 AND expires>now() RETURNING profile',
          [subject],
        );
        Json? profile = pending.isEmpty ? null : pending.first[0] as Json;
        if (profile != null &&
            profile.remove('emailHash') != hash(email.toLowerCase()))
          profile = null;
        final uid = id(), slug = 'workspace-${uid.substring(0, 12)}';
        final w = {
          'id': uid,
          'slug': slug,
          'name': demo
              ? 'Demo workspace'
              : profile?['company'] ?? 'Personal workspace',
          'demo': demo,
          'members': [
            {'name': name, 'subject': subject, 'role': 'OWNER'},
          ],
          'projects': [
            if (demo)
              project({
                  'name': 'Studio Notes',
                  'locale': 'en-US',
                  'android': 'com.mobimarkt.studionotes',
                  'ios': 'com.mobimarkt.studionotes',
                })
                ..['storeApps'] = {
                  for (final s in [
                    'GOOGLE_PLAY',
                    'APPLE_APP_STORE',
                    'SAMSUNG_GALAXY',
                    'HUAWEI_APPGALLERY',
                    'XIAOMI_GETAPPS',
                    'OPPO_APP_MARKET',
                    'VIVO_APP_STORE',
                    'HONOR_APP_MARKET',
                  ])
                    s: 'fixture-$s',
                },
          ],
          for (final key in [
            'releases',
            'connections',
            'assignments',
            'invites',
            'files',
            'apiClients',
          ])
            key: [],
        };
        if (demo) {
          w['connections'] = [
            for (final store in storeIds)
              {'store': store, 'state': 'DEMO', 'label': 'Demo $store'},
          ];
          w['files'] = [
            for (final format in ['APK', 'AAB', 'IPA'])
              {
                'id': id(),
                'projectId': (w['projects'] as List).first['id'],
                'name': 'studio-notes.$format',
                'format': format,
                'kind': 'build',
                'inspection': 'DEMO_FIXTURE',
                'bytes': 450000,
                'identifier': 'com.mobimarkt.studionotes',
                'sha256': hash('fixture:$format'),
              },
          ];
        }
        await sql(
          tx,
          r'INSERT INTO workspaces(id,slug,data) VALUES($1,$2,$3)',
          [uid, slug, w],
        );
        if (!demo)
          await sql(
            tx,
            r'INSERT INTO console_accounts(subject,home,profile) VALUES($1,$2,$3)',
            [subject, uid, profile],
          );
      }
      await sql(
        tx,
        r"""INSERT INTO sessions(token_hash,subject,name,email,demo,expires,mfa_at) VALUES($1,$2,$3,$4,$5,now()+interval '8 hours',CASE WHEN $5 THEN NULL ELSE now() END)""",
        [hash(token), subject, name, email, demo],
      );
    });
    return redirect(destination, 'mobimarkt_session', token, 28800);
  }
}
