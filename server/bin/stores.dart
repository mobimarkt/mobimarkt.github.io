import 'dart:convert';
import 'dart:io';

import 'package:jose/jose.dart';
import 'package:http/http.dart' as http;

String setting(String k) =>
    Platform.environment['MOBIMARKT_$k'] ??
    (throw FormatException('Configure MOBIMARKT_$k'));
String sign(String pem, String alg, Map claims, {String? kid}) {
  final now = DateTime.now().millisecondsSinceEpoch ~/ 1000;
  final builder = JsonWebSignatureBuilder()
    ..jsonContent = {...claims, 'iat': now, 'exp': now + 600}
    ..setProtectedHeader('typ', 'JWT');
  if (kid != null) builder.setProtectedHeader('kid', kid);
  builder.addRecipient(JsonWebKey.fromPem(pem), algorithm: alg);
  return builder.build().toCompactSerialization();
}

Future<Map> send(http.BaseRequest req) async {
  req.followRedirects = false;
  final res = await req
      .send()
      .then(http.Response.fromStream)
      .timeout(const Duration(minutes: 5));
  if (res.statusCode < 200 || res.statusCode >= 300)
    throw FormatException('Store HTTP ${res.statusCode}');
  return res.bodyBytes.isEmpty
      ? {}
      : jsonDecode(utf8.decode(res.bodyBytes)) as Map;
}

Future<String> google() async {
  final account = jsonDecode(
    await File(setting('PLAY_SERVICE_ACCOUNT_FILE')).readAsString(),
  );
  if (account['type'] != 'service_account')
    throw const FormatException('Expected service account');
  const url = 'https://oauth2.googleapis.com/token';
  final jwt = sign(account['private_key'], 'RS256', {
    'iss': account['client_email'],
    'aud': url,
    'scope': 'https://www.googleapis.com/auth/androidpublisher',
  });
  return (await send(
    http.Request('POST', Uri.parse(url))
      ..bodyFields = {
        'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer',
        'assertion': jwt,
      },
  ))['access_token'];
}

const play = 'https://androidpublisher.googleapis.com';
Future<Map> checkAccess(
  String store,
  String app,
  String token, {
  Future<Map> Function(http.BaseRequest) fetch = send,
}) async {
  if (!RegExp(r'^[a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_-]+)+$').hasMatch(app))
    throw const FormatException('Invalid identifier');
  final uri = store == 'play'
      ? Uri.parse(
          '$play/androidpublisher/v3/applications/$app/tracks/internal/releases',
        )
      : Uri.https('api.appstoreconnect.apple.com', '/v1/apps', {
          'filter[bundleId]': app,
          'limit': '2',
        });
  final data = await fetch(
    http.Request('GET', uri)..headers['Authorization'] = 'Bearer $token',
  );
  if (store == 'play' && data['releases'] is List)
    return {
      'store': 'GOOGLE_PLAY',
      'package': app,
      'track': 'internal',
      'releaseCount': data['releases'].length,
      'state': 'READ_ACCESS_VERIFIED',
    };
  if (store == 'apple' &&
      data['data'] is List &&
      data['data'].length == 1 &&
      data['data'].first['attributes']['bundleId'] == app)
    return {
      'store': 'APP_STORE',
      'bundleId': app,
      'appId': data['data'].first['id'],
      'state': 'READ_ACCESS_VERIFIED',
    };
  throw const FormatException('Store access could not be confirmed');
}

Future<Map> storeCommand(List<String> args) async {
  if (args.length != 3)
    throw const FormatException('Check store command arguments');
  if (args.first == 'play-internal') {
    const app = 'com.mobimarkt.android';
    if (args.last != '--confirm-internal' ||
        Platform.environment['MOBIMARKT_VALIDATED_PLAY_PACKAGE'] != app ||
        !args[1].endsWith('.aab'))
      throw const FormatException(
        'Internal upload requires validated Play access and explicit confirmation',
      );
    final file = File(args[1]).absolute;
    final verify = await Process.run('jarsigner', [
      '-J-Duser.language=en',
      '-verify',
      file.path,
    ]);
    if (verify.exitCode != 0 ||
        !verify.stdout.toString().contains('jar verified.') ||
        verify.stdout.toString().contains('unsigned entries'))
      throw const FormatException('Upload signature verification failed');
    final token = await google();
    await checkAccess('play', app, token);
    return internal(file, token);
  }
  if (args[1] == 'play') return checkAccess('play', args.last, await google());
  if (args[1] != 'apple') throw const FormatException('Expected play or apple');
  final token = sign(
    await File(setting('ASC_KEY_FILE')).readAsString(),
    'ES256',
    {'iss': setting('ASC_ISSUER_ID'), 'aud': 'appstoreconnect-v1'},
    kid: setting('ASC_KEY_ID'),
  );
  return checkAccess('apple', args.last, token);
}

Future<Map> internal(
  File file,
  String token, {
  Future<Map> Function(http.BaseRequest) fetch = send,
}) async {
  const app = 'com.mobimarkt.android';
  const base = '/androidpublisher/v3/applications/$app/edits';
  Future<Map> call(String method, String path, [Map? body]) {
    final req = http.Request(method, Uri.parse('$play$path'))
      ..headers['Authorization'] = 'Bearer $token';
    if (body != null) {
      req.headers['Content-Type'] = 'application/json';
      req.body = jsonEncode(body);
    }
    return fetch(req);
  }

  final edit = (await call('POST', base, {}))['id'];
  if (edit is! String || !RegExp(r'^[a-zA-Z0-9_-]{1,200}$').hasMatch(edit))
    throw const FormatException('Invalid edit');
  final route = '$base/$edit';
  try {
    final track = await call('GET', '$route/tracks/internal');
    if (track['track'] != 'internal' || (track['releases'] ?? []).isNotEmpty)
      throw const FormatException('Internal track unavailable or occupied');
    final bytes = await file.readAsBytes();
    final req =
        http.Request(
            'POST',
            Uri.parse('$play/upload$route/bundles?uploadType=media'),
          )
          ..headers.addAll({
            'Authorization': 'Bearer $token',
            'Content-Type': 'application/octet-stream',
          })
          ..bodyBytes = bytes;
    final version = (await fetch(req))['versionCode'].toString();
    if (!RegExp(r'^\d+$').hasMatch(version))
      throw const FormatException('Missing version code');
    await call('PUT', '$route/tracks/internal', {
      'track': 'internal',
      'releases': [
        {
          'status': 'completed',
          'versionCodes': [version],
        },
      ],
    });
    await call('POST', '$route:validate');
    await call('POST', '$route:commit');
    return {
      'package': app,
      'track': 'internal',
      'versionCode': version,
      'state': 'committed',
    };
  } catch (_) {
    try {
      await call('DELETE', route);
    } catch (_) {}
    rethrow;
  }
}
