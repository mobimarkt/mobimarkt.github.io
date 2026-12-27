import 'dart:convert';
import 'dart:io';

import 'package:http/http.dart' as http;

import 'package:uuid/uuid.dart';

import 'stores.dart';

const schemas = {
  'list_projects': <String>[],
  'list_builds': ['projectId'],
  'get_release_status': ['releaseId'],
  'preflight_release': ['releaseId'],
  'submit_approved_release': [
    'releaseId',
    'planId',
    'planHash',
    'targets',
    'requestKey',
  ],
};
Future<void> main(List<String> args) async {
  try {
    if (args.isEmpty || args.first == 'help') {
      stdout.writeln(
        'apps list | builds list PROJECT | upload PROJECT FILE | release create PROJECT MANIFEST | release status RELEASE | release preflight RELEASE | release submit RELEASE PLAN HASH TARGET... [--partial] | mcp | store-check play PACKAGE | store-check apple BUNDLE_ID',
      );
      return;
    }
    if (['store-check', 'play-internal'].contains(args.first)) {
      stdout.writeln(jsonEncode(await storeCommand(args)));
      return;
    }
    final env = Platform.environment;
    final url = Uri.parse(env['MOBIMARKT_API_URL'] ?? '');
    final slug = env['MOBIMARKT_WORKSPACE'] ?? '';
    final token = env['MOBIMARKT_API_TOKEN'] ?? '';
    if (url.host.isEmpty ||
        url.userInfo.isNotEmpty ||
        url.hasQuery ||
        url.hasFragment ||
        url.host.replaceFirst(RegExp(r'\.$'), '') == 'mobimarkt.github.io' ||
        !['', '/'].contains(url.path) ||
        !RegExp(r'^[a-z0-9-]+$').hasMatch(slug) ||
        !token.startsWith('md_') ||
        !(url.scheme == 'https' ||
            url.scheme == 'http' &&
                ['localhost', '127.0.0.1'].contains(url.host)))
      throw const FormatException(
        'Check MOBIMARKT_API_URL, MOBIMARKT_WORKSPACE and MOBIMARKT_API_TOKEN',
      );
    String key(String id) {
      if (!RegExp(r'^[0-9a-f-]{36}$').hasMatch(id))
        throw const FormatException('Expected a UUID');
      return id;
    }

    Future<dynamic> execute(List<String> cmd, {String? requestKey}) async {
      final path = switch (cmd) {
        ['apps', 'list'] => '/projects',
        ['builds', 'list', final id] => '/projects/${key(id)}/builds',
        ['upload', final id, _] => '/projects/${key(id)}/files',
        ['release', 'status', final id] => '/releases/${key(id)}',
        ['release', 'create', final id, _] => '/projects/${key(id)}/releases',
        ['release', 'preflight', final id] => '/releases/${key(id)}/preflight',
        ['release', 'submit', final id, _, _, _, ...] =>
          '/releases/${key(id)}/deploy',
        _ => throw const FormatException('Unknown command. See help.'),
      };
      final uri = url.resolve('/api/v1/organizations/$slug$path');
      final http.BaseRequest req;
      if (cmd.first == 'upload') {
        final file = File(cmd.last);
        final stream = http.StreamedRequest(
          'POST',
          uri.replace(queryParameters: {'name': file.uri.pathSegments.last}),
        )..contentLength = await file.length();
        req = stream;
      } else {
        final write = ['preflight', 'create', 'submit'].contains(cmd[1]);
        final json = http.Request(write ? 'POST' : 'GET', uri);
        req = json;
        if (write) {
          json.headers['Content-Type'] = 'application/json';
          if (cmd[1] == 'submit') {
            final ids = cmd
                .skip(5)
                .where((x) => x != '--partial')
                .map(key)
                .toList();
            if (ids.isEmpty)
              throw const FormatException('Select approved targets');
            json.headers['Idempotency-Key'] =
                requestKey ??
                env['MOBIMARKT_IDEMPOTENCY_KEY'] ??
                const Uuid().v4();
            json.body = jsonEncode({
              'planId': key(cmd[3]),
              'planHash': cmd[4],
              'targetIds': ids,
              'partial': cmd.contains('--partial'),
            });
          } else {
            json.body = cmd[1] == 'create'
                ? jsonEncode(jsonDecode(await File(cmd.last).readAsString()))
                : '{}';
          }
        }
      }
      req.followRedirects = false;
      req.headers['Authorization'] = 'Bearer $token';
      final response = req.send().then(http.Response.fromStream);
      if (req is http.StreamedRequest)
        await File(cmd.last).openRead().pipe(req.sink);
      final res = await response.timeout(const Duration(minutes: 5));
      if (res.statusCode != 200) throw HttpException('HTTP ${res.statusCode}');
      return jsonDecode(utf8.decode(res.bodyBytes));
    }

    if (args.first != 'mcp') {
      stdout.writeln(jsonEncode(await execute(args)));
      return;
    }
    await for (final line
        in stdin.transform(utf8.decoder).transform(const LineSplitter())) {
      dynamic rid;
      try {
        final msg = jsonDecode(line) as Map;
        if (!msg.containsKey('id')) continue;
        rid = msg['id'];
        final p = msg['params'] ?? {};
        final a = p['arguments'] ?? {};
        dynamic result;
        switch (msg['method']) {
          case 'initialize':
            result = {
              'protocolVersion': '2025-11-25',
              'capabilities': {'tools': {}},
              'serverInfo': {'name': 'mobimarkt', 'version': '1.0.0'},
            };
          case 'ping':
            result = {};
          case 'tools/list':
            result = {
              'tools': [
                for (final e in schemas.entries)
                  {
                    'name': e.key,
                    'inputSchema': {
                      'type': 'object',
                      'additionalProperties': false,
                      'required': e.value,
                      'properties': {
                        for (final k in e.value)
                          k: k == 'targets'
                              ? {
                                  'type': 'array',
                                  'items': {'type': 'string'},
                                  'minItems': 1,
                                }
                              : {'type': 'string'},
                      },
                    },
                  },
              ],
            };
          case 'tools/call':
            try {
              final name = p['name'];
              final fields = schemas[name]!;
              if (a is! Map ||
                  a.length != fields.length ||
                  !fields.every(
                    (k) => k == 'targets' ? a[k] is List : a[k] is String,
                  ))
                throw const FormatException();
              final cmd = switch (name) {
                'list_projects' => <String>['apps', 'list'],
                'list_builds' => <String>['builds', 'list', a['projectId']],
                'get_release_status' => <String>[
                  'release',
                  'status',
                  a['releaseId'],
                ],
                'preflight_release' => <String>[
                  'release',
                  'preflight',
                  a['releaseId'],
                ],
                'submit_approved_release' => <String>[
                  'release',
                  'submit',
                  a['releaseId'],
                  a['planId'],
                  a['planHash'],
                  ...List<String>.from(a['targets']),
                ],
                _ => throw const FormatException(),
              };
              result = {
                'content': [
                  {
                    'type': 'text',
                    'text': jsonEncode(
                      await execute(cmd, requestKey: a['requestKey']),
                    ),
                  },
                ],
              };
            } catch (_) {
              result = {
                'isError': true,
                'content': [
                  {
                    'type': 'text',
                    'text': 'Invalid parameters or request denied',
                  },
                ],
              };
            }
          default:
            stdout.writeln(
              jsonEncode({
                'jsonrpc': '2.0',
                'id': rid,
                'error': {'code': -32601, 'message': 'Unknown method'},
              }),
            );
            continue;
        }
        stdout.writeln(
          jsonEncode({'jsonrpc': '2.0', 'id': rid, 'result': result}),
        );
      } catch (_) {
        stdout.writeln(
          jsonEncode({
            'jsonrpc': '2.0',
            'id': rid,
            'error': {'code': -32700, 'message': 'Invalid request'},
          }),
        );
      }
    }
  } catch (e) {
    stderr.writeln(e is FormatException ? e.message : 'Request failed');
    exitCode = 1;
  }
}
