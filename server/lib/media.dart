part of 'service.dart';

// Accept private attachments only after membership has been checked. Object
// names are generated here and never derived from the supplied file name.
Future<Response> media(
  TxSession tx,
  Request r,
  Json w,
  Json actor,
  String path,
) async {
  final root = Directory(
    '${Platform.environment['MOBIMARKT_DATA_DIR'] ?? '.mobimarkt'}/objects',
  );
  final parts = path.split('/');
  if (r.method == 'GET' &&
      parts.length == 4 &&
      parts[1] == 'files' &&
      parts.last == 'content') {
    final record = (w['files'] as List)
        .where((f) => f['id'] == parts[2])
        .firstOrNull;
    check(
      record != null && Uuid.isValidUUID(fromString: parts[2]),
      404,
      'NOT_FOUND',
    );
    final stream = await openBlob(w, parts[2]);
    return Response.ok(
      stream,
      headers: {
        'content-type': 'application/octet-stream',
        'content-disposition': 'attachment',
        'cache-control': 'private, no-store',
        'x-content-type-options': 'nosniff',
      },
    );
  }
  check(
    ['ADMIN', 'OWNER', 'DEVELOPER'].contains(actor['role']),
    403,
    'FORBIDDEN',
  );
  check(
    r.method == 'POST' &&
        parts.length == 4 &&
        parts[1] == 'projects' &&
        parts.last == 'files',
  );
  check(w['projects'].any((p) => p['id'] == parts[2]), 404, 'NOT_FOUND');
  final name = field(r.url.queryParameters, 'name', 180);
  check(!RegExp(r'[\x00-\x1f/\\]').hasMatch(name) && name.contains('.'));
  final format = name.split('.').last.toUpperCase();
  final image = ['PNG', 'JPG', 'JPEG'].contains(format);
  check(image || ['APK', 'AAB', 'IPA'].contains(format), 422, 'FORMAT');
  check(w['files'].length < 500, 413, 'LIMIT');
  final uid = id();
  await root.create(recursive: true);
  final object = File('${root.path}/$uid');
  final sink = object.openWrite();
  var size = 0;
  try {
    final prefix = <int>[];
    await for (final chunk in r.read().timeout(const Duration(seconds: 30))) {
      size += chunk.length;
      check(
        size <=
            (image
                    ? 20
                    : w['demo']
                    ? 64
                    : 512) *
                1024 *
                1024,
        413,
        'LIMIT',
      );
      prefix.addAll(chunk.take(8 - prefix.length));
      sink.add(chunk);
      await sink.flush();
    }
    await sink.close();
    final signature = hexPrefix(prefix);
    check(
      format == 'PNG'
          ? signature == '89504e470d0a1a0a'
          : image
          ? signature.startsWith('ffd8ff')
          : signature.startsWith('504b0304'),
      422,
      'FORMAT',
    );
    final inspection = await inspectUpload(
      object.path,
      format,
      image,
      lookup(w['projects'], 'id', parts[2])!,
    );
    final mime = image
        ? (format == 'PNG' ? 'image/png' : 'image/jpeg')
        : 'application/zip';
    final record = {
      'id': uid,
      'projectId': parts[2],
      'name': name,
      'format': format,
      'bytes': size,
      'createdAt': now(),
      'kind': image ? 'asset' : 'build',
      'media': mime,
      ...inspection,
      'sha256': (await sha256.bind(object.openRead()).first).toString(),
    };
    await persistBlob(w, uid, object, mime);
    w['files'].add(record);
    await sql(tx, r'UPDATE workspaces SET data=$1 WHERE id=$2', [w, w['id']]);
    return jsonResponse(record);
  } catch (_) {
    await sink.close();
    if (await object.exists()) await object.delete();
    rethrow;
  }
}

String hexPrefix(List<int> bytes) =>
    bytes.map((b) => b.toRadixString(16).padLeft(2, '0')).join();
