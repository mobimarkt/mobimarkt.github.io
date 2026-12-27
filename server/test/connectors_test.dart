import 'dart:io';
import 'dart:convert';

import 'package:crypto/crypto.dart';

import 'package:test/test.dart';
import 'package:mobimarkt_server/service.dart';

import '../bin/stores.dart';

void main() {
  test('Stripe signature checks exact bytes and freshness; prices come from catalog', () {
    final raw = utf8.encode('{"example":true}');
    final digest = Hmac(
      sha256,
      utf8.encode('test-secret'),
    ).convert([...utf8.encode('1000.'), ...raw]);
    final header = 't=1000,v1=$digest';
    expect(validWebhook(raw, header, 'test-secret', 1001), isTrue);
    expect(validWebhook(raw, header, 'test-secret', 1301), isFalse);
    expect(validWebhook([...raw, 32], header, 'test-secret', 1001), isFalse);
    final billing = Billing('https://example.org', false, {});
    expect(billing.amount('team.month.TRY'), greaterThan(0));
    expect(billing.enabled, isFalse);
  });

  test(
    'Store checks require the requested app and read-only requests',
    () async {
      final r = await checkAccess(
        'play',
        'com.example.app',
        'fake',
        fetch: (req) async {
          expect(req.method, 'GET');
          expect(req.url.host, 'androidpublisher.googleapis.com');
          return {
            'releases': [{}],
          };
        },
      );
      expect(r['releaseCount'], 1);
      await expectLater(
        checkAccess(
          'apple',
          'com.example.app',
          'fake',
          fetch: (req) async {
            expect(req.method, 'GET');
            expect(
              req.url.queryParameters['filter[bundleId]'],
              'com.example.app',
            );
            return {
              'data': [
                {
                  'attributes': {'bundleId': 'com.other.app'},
                },
              ],
            };
          },
        ),
        throwsFormatException,
      );
    },
  );
  test('Internal track cleanup on occupied track without upload', () async {
    final calls = <String>[];
    await expectLater(
      internal(
        File('absent'),
        'fake',
        fetch: (req) async {
          calls.add(req.method);
          return {
            'id': 'edit',
            'track': 'internal',
            'releases': [{}],
          };
        },
      ),
      throwsFormatException,
    );
    expect(calls, ['POST', 'GET', 'DELETE']);
  });
  test('Samsung account isolation and grouped store state', () async {
    final dir = await Directory.systemTemp.createTemp('mobimarkt-test');
    addTearDown(() => dir.delete(recursive: true));
    await Directory('${dir.path}/org').create();
    for (final name in ['SAMSUNG_GALAXY', 'SAMSUNG_SERVICE_ACCOUNT']) {
      await File('${dir.path}/org/$name.token').writeAsString('fake-$name');
    }
    final reader = StoreReader(
      dir.path,
      send: (uri, token, account) async {
        expect(token, 'fake-SAMSUNG_GALAXY');
        expect(account, 'fake-SAMSUNG_SERVICE_ACCOUNT');
        return [
          for (final state in ['REGISTERING', 'FOR_SALE'])
            {
              'contentId': '12345',
              'contentName': 'Test',
              'contentStatus': state,
            },
        ];
      },
    );
    await expectLater(
      reader.read('other', 'SAMSUNG_GALAXY'),
      throwsA(isA<Problem>()),
    );
    expect(
      (await reader.read('org', 'SAMSUNG_GALAXY')).single['state'],
      'LIVE',
    );
  });
}
