import 'dart:io';

import 'package:jose/jose.dart';

import 'dart:convert';

import 'package:crypto/crypto.dart';
import 'package:postgres/postgres.dart';
import 'package:mobimarkt_server/service.dart';
import 'package:shelf/shelf.dart';
import 'package:test/test.dart';

const app = 'https://test.invalid';
final sub = id().replaceAll('-', '');
const env = {
  'OIDC_ISSUER': 'https://issuer.invalid',
  'OIDC_CLIENT_SECRET': 'test',
  'MOBIMARKT_STRIPE_SECRET_KEY': 'sk_test_fake',
  'MOBIMARKT_STRIPE_WEBHOOK_SECRET': 'test-secret',
  'MOBIMARKT_STRIPE_PRICES': '{"solo.month.USD":"price_mock"}',
};

class MockId extends Identity {
  MockId() : super(app, env);
  late String nonce, challenge;
  bool otp = false;
  late final signingKey = JsonWebKey.generate('RS256', keyBitLength: 2048);
  Json get key => {
    for (final k in ['kty', 'n', 'e']) k: signingKey.toJson()[k],
    'kid': 'test',
  };
  @override
  Future<Json> fetch(String url, [Map<String, String>? body]) async {
    if (url.endsWith('configuration'))
      return {
        'issuer': issuer,
        'authorization_endpoint': '$issuer/auth',
        'token_endpoint': '$issuer/token',
        'jwks_uri': '$issuer/keys',
      };
    if (url.endsWith('/keys'))
      return {
        'keys': [key],
      };
    expect(
      base64Url
          .encode(sha256.convert(utf8.encode(body!['code_verifier']!)).bytes)
          .replaceAll('=', ''),
      challenge,
    );
    final time = DateTime.now().millisecondsSinceEpoch ~/ 1000;
    final c = {
      'iss': issuer,
      'sub': sub,
      'aud': client,
      'exp': time + 600,
      'iat': time,
      'auth_time': time,
      'nonce': nonce,
      'amr': ['pwd', if (otp) 'otp'],
      'email_verified': true,
      'email': 'user@qa.invalid',
    };
    final builder = JsonWebSignatureBuilder()
      ..jsonContent = c
      ..setProtectedHeader('kid', 'test')
      ..addRecipient(signingKey, algorithm: 'RS256');
    return {'id_token': builder.build().toCompactSerialization()};
  }
}

class TestApp extends Service {
  TestApp(Pool pool) : super(pool, app, false, env: env);
  @override
  final MockId identity = MockId();
  late String uid;
  int checkout = 0;
  @override
  late final Billing billing = Billing(
    app,
    false,
    env,
    transport: (req) async {
      final price = {
        'id': 'price_mock',
        'currency': 'usd',
        'unit_amount': billing.amount('solo.month.USD'),
        'active': true,
        'livemode': false,
        'recurring': {'interval': 'month'},
      };
      switch (req.url.path) {
        case '/v1/prices/price_mock':
          return price;
        case '/v1/checkout/sessions':
          checkout++;
          expect(req.bodyFields['metadata[workspace]'], uid);
          return {'url': 'https://checkout.stripe.com/test'};
        case final path when path == '/v1/subscriptions/sub_$sub':
          return {
            'customer': 'cus_$sub',
            'livemode': false,
            'metadata': {'workspace': uid, 'sku': 'solo.month.USD'},
            'items': {
              'data': [
                {'price': price},
              ],
            },
            'status': 'active',
          };
        case '/v1/billing_portal/sessions':
          return {'url': 'https://billing.stripe.com/test'};
        default:
          throw StateError(req.url.path);
      }
    },
  );
}

void main() {
  test(
    'Company registration, MFA, billing, webhook deduplication, portal',
    () async {
      final db = Pool.withUrl(
        Platform.environment['MOBIMARKT_TEST_DATABASE_URL']!,
      );
      addTearDown(db.close);
      await migrate(db);
      final service = TestApp(db);
      String cookie = '';
      Future<Response> call(
        String path, {
        Json? body,
        int status = 200,
        Map<String, String> headers = const {},
      }) async {
        final r = await service.handle(
          Request(
            body == null ? 'GET' : 'POST',
            Uri.parse('$app$path'),
            headers: {'cookie': cookie, 'origin': app, ...headers},
            body: body == null ? null : jsonEncode(body),
          ),
        );
        expect(r.statusCode, status, reason: path);
        cookie = r.headers['set-cookie']?.split(';').first ?? cookie;
        return r;
      }

      Future<void> login(bool create, int expected) async {
        final start = await call(
          '/auth/start',
          body: {
            'action': create ? 'register' : 'login',
            'email': 'user@qa.invalid',
            'accountType': 'company',
            'company': 'QA Studio',
            'fullName': 'QA Operator',
          },
          status: 303,
        );
        final q = Uri.parse(start.headers['location']!).queryParameters;
        service.identity.nonce = q['nonce']!;
        service.identity.challenge = q['code_challenge']!;
        await call(
          '/auth/callback?code=test&state=${q['state']}',
          status: expected,
        );
      }

      await login(true, 303);
      await login(false, 403);
      service.identity.otp = true;
      await login(false, 303);
      final w = jsonDecode(
        await (await call('/api/console/session')).readAsString(),
      )['workspaces'].single;
      expect(w['name'], 'QA Studio');
      service.uid = w['id'];
      print('Registration, PKCE, password-only denial, OTP session OK');
      final base = '/api/console/workspaces/${w['slug']}/billing';
      final body = {'plan': 'solo', 'currency': 'USD', 'cadence': 'month'};
      for (var i = 0; i < 2; i++) {
        await call('$base/checkout', body: body);
      }
      expect(service.checkout, 1);
      final event = {
        'id': 'evt_$sub',
        'livemode': false,
        'type': 'customer.subscription.created',
        'data': {
          'object': {'id': 'sub_$sub'},
        },
      };
      final ts = DateTime.now().millisecondsSinceEpoch ~/ 1000;
      final mac = Hmac(
        sha256,
        utf8.encode('test-secret'),
      ).convert(utf8.encode('$ts.${jsonEncode(event)}'));
      for (var i = 0; i < 2; i++) {
        await call(
          '/api/webhooks/stripe',
          body: event,
          headers: {'stripe-signature': 't=$ts,v1=$mac'},
        );
      }
      expect(
        jsonDecode(await (await call(base)).readAsString())['status'],
        'active',
      );
      await call('$base/checkout', body: body, status: 409);
      await call('$base/portal', body: {});
      print('Checkout, duplicate webhook, active subscription and portal OK');
    },
    skip: Platform.environment['MOBIMARKT_TEST_DATABASE_URL'] == null
        ? 'Set MOBIMARKT_TEST_DATABASE_URL'
        : false,
  );
}
