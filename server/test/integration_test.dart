import 'dart:convert';
import 'dart:io';

import 'package:image/image.dart' as img;

import 'package:postgres/postgres.dart';
import 'package:shelf/shelf.dart';
import 'package:mobimarkt_server/service.dart';
import 'package:test/test.dart';

void main() {
  final url = Platform.environment['MOBIMARKT_TEST_DATABASE_URL'];
  test(
    'PostgreSQL, session isolation, pairing, revision and revocation',
    () async {
      final db = Pool.withUrl(url!);
      addTearDown(db.close);
      await migrate(db);
      await migrate(db);
      final bucket = id();
      await limit(db, bucket, 1);
      await expectLater(
        limit(db, bucket, 1),
        throwsA(isA<Problem>().having((p) => p.status, 'status', 429)),
      );
      const origin = 'http://localhost:8180';
      final service = Service(db, origin, true);
      String cookie = '', bearer = '';
      Future<Json> call(
        String path, {
        String method = 'GET',
        Json? body,
        int code = 200,
        int? rev,
        bool foreign = false,
      }) async {
        final r = await service.handle(
          Request(
            method,
            Uri.parse('$origin$path'),
            headers: {
              if (path.endsWith('/deploy') ||
                  path.endsWith('/submit') ||
                  path.endsWith('/screenshot-drafts'))
                'idempotency-key': 'request-001',
              'origin': foreign ? 'https://invalid.example' : origin,
              'cookie': cookie,
              'authorization': 'Bearer $bearer',
              if (rev != null) 'if-match': '$rev',
            },
            body: body == null ? null : jsonEncode(body),
          ),
        );
        final text = await r.readAsString();
        expect(r.statusCode, code, reason: '$path $text');
        if (r.headers['set-cookie'] != null)
          cookie = r.headers['set-cookie']!.split(';').first;
        final value = text.isEmpty ? {} : jsonDecode(text);
        return value is List
            ? {'items': value}
            : Map<String, dynamic>.from(value);
      }

      await call('/auth/demo', method: 'POST', code: 403, foreign: true);
      await call('/auth/demo', method: 'POST', code: 303);
      final w = (await call('/api/console/session'))['workspaces'].first;
      final root = '/api/console/workspaces/${w['slug']}';
      final project = (await call('$root/projects'))['items'].first;
      expect(
        (await call(
          '$root/files',
        ))['items'].where((f) => f['kind'] == 'build').length,
        3,
      );
      final grant = await call(
        '$root/automation',
        method: 'POST',
        body: {'projectId': project['id'], 'draft': true},
      );
      bearer = grant['token'];
      final cli = '/api/v1/organizations/${w['slug']}';
      expect((await call('$cli/projects'))['items'].length, 1);
      await call(
        '$cli/projects/${id()}/releases',
        method: 'POST',
        body: {'version': 'bad', 'notes': ''},
        code: 403,
      );
      await call('$root/automation/${grant['id']}', method: 'DELETE');
      await call('$cli/projects', code: 401);
      bearer = '';
      final capture = img.encodePng(img.Image(width: 360, height: 640));
      final upload = await service.handle(
        Request(
          'POST',
          Uri.parse(
            '$origin$root/projects/${project['id']}/files?name=test.png',
          ),
          headers: {'origin': origin, 'cookie': cookie},
          body: capture,
        ),
      );
      expect(upload.statusCode, 200);
      final file = jsonDecode(await upload.readAsString());
      final download = '$root/files/${file['id']}/content';
      final binary = await service.handle(
        Request(
          'GET',
          Uri.parse('$origin$download'),
          headers: {'cookie': cookie},
        ),
      );
      expect(
        await binary.read().expand((chunk) => chunk).toList(),
        hasLength(capture.length),
      );
      final projectRoute = '/projects/${project['id']}';
      final bad = await service.handle(
        Request(
          'POST',
          Uri.parse('$origin$root$projectRoute/files?name=fake.png'),
          headers: {'origin': origin, 'cookie': cookie},
          body: [137, 80, 78, 71, 13, 10, 26, 10],
        ),
      );
      expect(bad.statusCode, 422);
      expect(file['inspection'], 'IMAGE_VERIFIED');
      final render = {
        'sourceId': file['id'],
        'slotId': 'PLAY_PHONE',
        'width': 360,
        'height': 640,
        'provider': 'gemini',
        'prompt': 'Blue sky',
      };
      final resultFile = await call(
        '$root$projectRoute/screenshot-drafts',
        method: 'POST',
        body: render,
      );
      expect(resultFile['screenshot']['demo'], true);
      expect(
        (await call(
          '$root$projectRoute/screenshot-drafts',
          method: 'POST',
          body: render,
        ))['id'],
        resultFile['id'],
      );
      await call(
        '$root$projectRoute/screenshot-drafts',
        method: 'POST',
        body: {...render, 'prompt': 'other'},
        code: 409,
      );
      await call(
        '$root$projectRoute/screenshot-review',
        method: 'POST',
        body: {
          'assetId': resultFile['id'],
          'slotId': 'PLAY_PHONE',
          'locale': 'en-US',
          'revision': 1,
          'confirmedCapture': false,
        },
        code: 422,
      );
      await call(
        '$root/ai/gemini',
        method: 'PUT',
        body: {'apiKey': 'fixture-not-real'},
        code: 503,
      );
      await call('$root/billing/checkout', method: 'POST', body: {}, code: 403);
      expect((await call('$root/billing'))['checkout'], false);
      const app = {
        'id': 'test.app',
        'identifier': 'test.app',
        'name': 'Imported',
      };
      await call(
        '$root/inventory/GOOGLE_PLAY',
        method: 'PUT',
        body: {
          'apps': [app, app],
        },
        code: 422,
      );
      await call(
        '$root/inventory/GOOGLE_PLAY',
        method: 'PUT',
        body: {
          'apps': [app],
        },
      );
      final linked = await call(
        '$root/inventory/project',
        method: 'POST',
        body: {'store': 'GOOGLE_PLAY', 'id': 'test.app'},
      );
      final imported = '$root/projects/${linked['id']}';
      await call(
        '$imported/listing',
        method: 'PUT',
        rev: 1,
        body: {
          'locale': 'tr-TR',
          'fields': {'title': 'Başlık'},
        },
      );
      await call(
        '$imported/listing',
        method: 'PUT',
        rev: 2,
        body: {
          'locale': 'tr-TR',
          'store': 'GOOGLE_PLAY',
          'overrides': {'summary': 'Açıklama'},
        },
      );
      await call(
        '$imported/listing',
        method: 'PUT',
        rev: 3,
        body: {'locale': 'en-US', 'remove': true},
        code: 422,
      );
      final planner = {
        'revision': 0,
        'releases': [
          {'version': '1.0'},
        ],
      };
      await call('$imported/planner', method: 'PUT', body: planner);
      await call('$imported/planner', method: 'PUT', body: planner, code: 409);
      final details = await call('$root/details');
      expect(
        details['projects'].last['overrides']['GOOGLE_PLAY/tr-TR']['summary'],
        'Açıklama',
      );
      expect(details['members'].first.containsKey('subject'), false);
      final listing = '/projects/${project['id']}/listing/en-US';
      await call(
        '$root$listing',
        method: 'PATCH',
        rev: 1,
        body: {'summary': 'New'},
      );
      await call(
        '$root$listing',
        method: 'PATCH',
        rev: 1,
        body: {'summary': 'Old'},
        code: 409,
      );
      await call(
        '$root/projects/${project['id']}/releases',
        method: 'POST',
        body: {'version': '2.0', 'notes': 'Demo'},
      );
      const api = '/api/mobile/v1';
      await call('$api/projects', code: 401);
      final pair = await call(
        '$api/pair/start',
        method: 'POST',
        body: {'deviceName': 'Test'},
      );
      final confirm = {'userCode': pair['userCode'], 'workspaceId': w['id']};
      await call('$api/pair/confirm', method: 'POST', body: confirm);
      await call('$api/pair/confirm', method: 'POST', body: confirm, code: 400);
      bearer = (await call(
        '$api/pair/poll',
        method: 'POST',
        body: {'deviceCode': pair['deviceCode']},
      ))['accessToken'];
      expect((await call('$api$listing'))['summary'], 'New');
      final releases = (await call('$api/releases'))['items'];
      expect(releases.length, 1);
      final route = '/releases/${releases.first['id']}';
      final mobileToken = bearer;
      final draft = await call(
        '$root/automation',
        method: 'POST',
        body: {'projectId': project['id'], 'draft': true},
      );
      bearer = draft['token'];
      await call('$cli$route/approve', method: 'POST', code: 403);
      await call('$cli$route/deploy', method: 'POST', code: 403);
      await call('$cli/releases/${id()}/preflight', method: 'POST', code: 404);
      final result = await call(
        '$cli$route/preflight',
        method: 'POST',
        foreign: true,
      );
      bearer = mobileToken;
      final plan = {'planId': result['id'], 'planHash': result['hash']};
      await call('$api$route/approve', method: 'POST', body: plan, code: 403);
      await call('$root$route/approve', method: 'POST', body: plan);
      final current = (await call('$api$route'))['approvedPlan'];
      final payload = {
        ...plan,
        'targetIds': [for (final t in current['targets']) t['id']],
      };
      final submitted = await call(
        '$api$route/submit',
        method: 'POST',
        body: payload,
      );
      expect(submitted['status'], 'QUEUED');
      expect(
        (await call(
          '$api$route/submit',
          method: 'POST',
          body: payload,
        ))['operationId'],
        submitted['operationId'],
      );
      await call('$api$route/submit', method: 'POST', body: plan, code: 409);
      while (await processNext(db, true)) {}
      final after = (await call('$api$route'))['targets'];
      expect(after.first['state'], 'DEMO_SIMULATED');
      final retry = after.firstWhere((t) => t['store'] == 'SAMSUNG_GALAXY');
      expect(retry['state'], 'RETRY_WAIT');
      await call('$root$route/targets/${retry['id']}/retry', method: 'POST');
      expect(await processNext(db, true), true);
      expect(
        (await call('$api$route'))['targets'][2]['state'],
        'DEMO_SIMULATED',
      );
      final publisher = await call(
        '$root/automation',
        method: 'POST',
        body: {'projectId': project['id'], 'draft': true, 'submit': true},
      );
      bearer = publisher['token'];
      final batch = await call(
        '$cli/projects/${project['id']}/releases',
        method: 'POST',
        body: {'version': '3.0', 'notes': 'Revocation test'},
      );
      final path = '/releases/${batch['id']}';
      final manifest = await call('$cli$path/preflight', method: 'POST');
      final approval = {'planId': manifest['id'], 'planHash': manifest['hash']};
      await call('$root$path/approve', method: 'POST', body: approval);
      final approved = (await call('$cli$path'))['approvedPlan'];
      await call(
        '$cli$path/deploy',
        method: 'POST',
        body: {
          ...approval,
          'partial': true,
          'targetIds': [approved['targets'].first['id']],
        },
      );
      await call('$root/automation/${publisher['id']}', method: 'DELETE');
      while (await processNext(db, true)) {}
      expect((await call('$root$path'))['targets'].first['state'], 'BLOCKED');
      bearer = mobileToken;
      final rev =
          (await call('$root/projects'))['items'].firstWhere(
                (p) => p['id'] == project['id'],
              )['revision']
              as int;
      final review = {
        'assetId': resultFile['id'],
        'slotId': 'PLAY_PHONE',
        'locale': 'en-US',
        'revision': rev,
        'confirmedCapture': true,
      };
      final assignment = await call(
        '$root$projectRoute/screenshot-review',
        method: 'POST',
        body: review,
      );
      await call(
        '$root$projectRoute/screenshot-review',
        method: 'POST',
        body: {...review, 'revision': rev + 1},
        code: 422,
      );
      final remove = {...assignment, 'remove': true};
      await call(
        '$root$projectRoute/assignments',
        method: 'PUT',
        rev: rev + 1,
        body: remove,
      );
      await call(
        '$root$projectRoute/assignments',
        method: 'PUT',
        rev: rev + 2,
        body: remove,
        code: 404,
      );
      await call('$api/projects', method: 'POST', body: {}, code: 404);
      await call('/auth/demo', method: 'POST', code: 303);
      await call('$root/projects', code: 404);
      await call(download, code: 404);
      await call('$api/files', code: 404);
      await call('$api/session', method: 'DELETE');
      await call('$api/session', code: 401);
    },
    skip: url == null ? 'Set MOBIMARKT_TEST_DATABASE_URL' : false,
  );
}
