part of 'service.dart';

String get region => Platform.environment['AWS_REGION'] ?? 'us-east-1';
Directory get objects => Directory(
  '${Platform.environment['MOBIMARKT_DATA_DIR'] ?? '.mobimarkt'}/objects',
);
String? bucket(Json w) =>
    w['demo'] == true ? null : Platform.environment['MOBIMARKT_S3_BUCKET'];
s3.S3 storage() => s3.S3(
  region: region,
  endpointUrl: Platform.environment['MOBIMARKT_S3_ENDPOINT'],
);
Future<void> persistBlob(
  Json w,
  String uid,
  File file,
  String contentType,
) async {
  if (bucket(w) == null) return;
  final client = storage();
  try {
    await client.putObject(
      bucket: bucket(w)!,
      key: 'organizations/${w['id']}/objects/$uid',
      body: await file.readAsBytes(),
      contentType: contentType,
    );
    await file.delete();
  } finally {
    client.close();
  }
}

Future<Stream<List<int>>> openBlob(Json w, String uid) async {
  check(
    Uuid.isValidUUID(fromString: uid) && lookup(w['files'], 'id', uid) != null,
    404,
    'NOT_FOUND',
  );
  if (bucket(w) == null) {
    final local = File('${objects.path}/$uid');
    check(await local.exists(), 404, 'NOT_FOUND');
    return local.openRead();
  }
  final client = storage();
  try {
    final result = await client.getObject(
      bucket: bucket(w)!,
      key: 'organizations/${w['id']}/objects/$uid',
    );
    return Stream.value(result.body!);
  } finally {
    client.close();
  }
}

img.Image decodeCapture(Uint8List bytes) {
  try {
    final img.Decoder decoder = bytes.first == 137
        ? img.PngDecoder()
        : img.JpegDecoder();
    final info = decoder.startDecode(bytes);
    check(
      info != null &&
          info.width > 0 &&
          info.height > 0 &&
          info.width * info.height <= 24000000 &&
          info.numFrames == 1,
      422,
      'IMAGE_SIZE',
    );
    final result = decoder.decodeFrame(0);
    if (result != null) return result;
  } on Problem {
    rethrow;
  } catch (_) {}
  throw Problem(422, 'INVALID_IMAGE');
}

Json inspectImage(String path) {
  final im = decodeCapture(File(path).readAsBytesSync());
  return {
    'inspection': 'IMAGE_VERIFIED',
    'width': im.width,
    'height': im.height,
    'alpha': im.hasAlpha,
  };
}

bool validArchive(String path, String format) {
  final input = archive.InputFileStream(path);
  try {
    final entries = archive.ZipDecoder().decodeStream(input);
    if (entries.isEmpty || entries.length > 100000) return false;
    var manifest = false, total = 0;
    for (final entry in entries) {
      final name = entry.name.replaceAll('\\', '/');
      total += entry.size;
      if (name.startsWith('/') ||
          name.split('/').contains('..') ||
          entry.size < 0 ||
          total > 4294967296)
        return false;
      if (!entry.isFile || entry.size == 0) continue;
      manifest |= switch (format) {
        'APK' => name == 'AndroidManifest.xml',
        'AAB' => name == 'base/manifest/AndroidManifest.xml',
        _ => RegExp(r'^Payload/[^/]+\.app/Info\.plist$').hasMatch(name),
      };
    }
    return manifest;
  } catch (_) {
    return false;
  } finally {
    input.closeSync();
  }
}

Future<Json> inspectUpload(
  String path,
  String format,
  bool image,
  Json p,
) async {
  if (image) return Isolate.run(() => inspectImage(path));
  check(
    await Isolate.run(() => validArchive(path, format)),
    422,
    'BUILD_STRUCTURE',
  );
  final inspector = Platform.environment['MOBIMARKT_BUILD_INSPECTOR'];
  if (inspector == null || inspector.isEmpty)
    return {'inspection': 'STRUCTURE_ONLY'};
  final proc = await Process.start(inspector, [
    format,
    File(path).absolute.path,
  ], runInShell: false);
  proc.stderr.drain<void>();
  final output = <int>[];
  final drain = proc.stdout.forEach((buf) {
    if (output.length <= 16000) output.addAll(buf);
  });
  final status = await proc.exitCode.timeout(
    const Duration(seconds: 30),
    onTimeout: () {
      proc.kill();
      return -1;
    },
  );
  await drain;
  check(status == 0 && output.length <= 16000, 422, 'SIGNATURE_INVALID');
  final Json data = jsonDecode(utf8.decode(output));
  check(
    field(data, 'identifier', 255) == p[format == 'IPA' ? 'ios' : 'android'],
    422,
    'IDENTIFIER_MISMATCH',
  );
  check(
    RegExp(r'^[0-9]{1,20}$').hasMatch(data['versionCode'].toString()) &&
        RegExp(r'^[A-Fa-f0-9]{64}$').hasMatch(data['signer'] ?? ''),
    422,
    'INSPECTOR_RESPONSE',
  );
  return {
    'inspection': 'VERIFIED',
    ...pick(data, ['identifier', 'signer', 'versionCode']),
  };
}
