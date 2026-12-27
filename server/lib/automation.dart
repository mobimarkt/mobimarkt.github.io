part of 'service.dart';

Future<Response> automation(
  TxSession tx,
  Request request,
  RegExpMatch route,
  Json body,
  bool demo,
) async {
  final auth = request.headers['authorization'] ?? '';
  check(auth.startsWith('Bearer md_'), 401, 'UNAUTHORIZED');
  final workspaceData = await load(tx, route[1]!, false);
  final digest = hash(auth.substring(7));
  final token = (workspaceData['apiClients'] as List)
      .where((t) => t['hash'] == digest)
      .firstOrNull;
  check(
    token != null && DateTime.parse(token['expiresAt']).isAfter(DateTime.now()),
    401,
    'UNAUTHORIZED',
  );
  await limit(tx, 'automation:${token['id']}', 240);
  final actor = membership(workspaceData, token['by'], demo);
  final projectId = token['projectId'];
  final path = route[2]!;
  final read = request.method == 'GET';
  final parts = path.split('/');
  final isRelease = parts.length >= 3 && parts[1] == 'releases';
  if (isRelease)
    check(
      lookup(workspaceData['releases'], 'id', parts[2])?['projectId'] ==
          projectId,
      404,
      'NOT_FOUND',
    );
  final upload = path == '/projects/$projectId/files';
  final draft =
      path == '/projects/$projectId/releases' ||
      upload ||
      isRelease && parts.length == 4 && parts.last == 'preflight';
  final deploy = isRelease && parts.length == 4 && parts.last == 'deploy';
  check(
    read && token['scopes'].contains('read') ||
        request.method == 'POST' &&
            (draft && token['scopes'].contains('draft') ||
                deploy && token['scopes'].contains('submit')),
    403,
    'TOKEN_SCOPE',
  );
  if (upload && !read) return media(tx, request, workspaceData, actor, path);
  if (read) {
    check(
      path == '/projects' ||
          path == '/projects/$projectId/builds' ||
          RegExp(r'^/releases/[a-f0-9-]+$').hasMatch(path),
      403,
      'TOKEN_SCOPE',
    );
    if (path.endsWith('/builds')) {
      return jsonResponse([
        for (final f in workspaceData['files'])
          if (f['projectId'] == projectId && f['kind'] == 'build')
            pick(f, ['id', 'name', 'format', 'bytes', 'sha256', 'inspection']),
      ]);
    }
    // Filter an in-memory view only for reads. Never save this projection.
    workspaceData['projects'].removeWhere((p) => p['id'] != projectId);
    workspaceData['releases'].removeWhere((r) => r['projectId'] != projectId);
  }
  return workspace(tx, request, path, body, workspaceData, {
    ...actor,
    'clientId': token['id'],
  }, false);
}
