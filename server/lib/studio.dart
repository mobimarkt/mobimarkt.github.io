part of 'service.dart';

bool acceptsSlot(Json slot, int width, int height) {
  if (width <= 0 || height <= 0) return false;
  if (slot['exact'] != null)
    return slot['exact'].any((size) => size[0] == width && size[1] == height);
  final smallest = min(width, height), largest = max(width, height);
  return smallest >= (slot['family'] == 'Watch' ? 384 : 320) &&
      largest <= 3840 &&
      largest <= smallest * 2 &&
      (slot['family'] != 'Headset' || width >= 1920 && height >= 1200) &&
      (slot['aspect'] == null ||
          (width / height - slot['aspect']).abs() < .005);
}

Uint8List composeCapture(
  Uint8List capture,
  Uint8List? background,
  int width,
  int height,
) {
  final original = decodeCapture(capture);
  final canvas = background == null
      ? img.fill(
          img.Image(width: width, height: height),
          color: img.ColorRgb8(23, 48, 113),
        )
      : img.copyResizeCropSquare(
          decodeCapture(background),
          size: max(width, height),
        );
  final output = background == null
      ? canvas
      : img
            .copyCrop(
              canvas,
              x: (canvas.width - width) ~/ 2,
              y: (canvas.height - height) ~/ 2,
              width: width,
              height: height,
            )
            .convert(numChannels: 3);
  final scale = min(
    width * .90 / original.width,
    height * .90 / original.height,
  );
  final screen = img.copyResize(
    original,
    width: max(1, (original.width * scale).round()),
    height: max(1, (original.height * scale).round()),
    interpolation: img.Interpolation.linear,
  );
  img.compositeImage(
    output,
    screen,
    dstX: (width - screen.width) ~/ 2,
    dstY: (height - screen.height) ~/ 2,
  );
  return img.encodePng(output);
}

class Studio {
  final TxSession tx;
  final Json w, actor;
  Studio(this.tx, this.w, this.actor);
  String get user => hash(actor['subject']);
  String? get key => Platform.environment['MOBIMARKT_AI_KMS_KEY_ID'];
  Map<String, String> context(String provider) => {
    'workspace': w['id'],
    'purpose':
        Platform.environment['MOBIMARKT_AI_CONTEXT_PURPOSE'] ??
        'mobimarkt-ai-key',
    'user': user,
    'provider': provider,
  };
  bool get configured => w['demo'] == false && (key ?? '').isNotEmpty;
  Future<Json> settings(String path, String method, Json data) async {
    if (path == '/ai' && method == 'GET') {
      final rows = await sql(
        tx,
        r'SELECT provider FROM ai_credentials WHERE org_id=$1 AND subject_hash=$2',
        [w['id'], user],
      );
      return {
        'configured': configured,
        'demo': w['demo'],
        'providers': [
          for (final p in mediaCatalog['providers'])
            {...p, 'connected': rows.any((row) => row[0] == p['id'])},
        ],
      };
    }
    final provider = path.split('/')[2];
    final model = lookup(mediaCatalog['providers'], 'id', provider);
    if (model == null) throw Problem(422, 'UNKNOWN_AI_PROVIDER');
    final params = [w['id'], user, provider];
    if (method == 'DELETE') {
      await sql(
        tx,
        r'DELETE FROM ai_credentials WHERE org_id=$1 AND subject_hash=$2 AND provider=$3',
        params,
      );
      return {'status': 'deleted'};
    }
    if (method == 'PUT') {
      check(configured, 503, 'AI_KEYS_DISABLED');
      final token = field(data, 'apiKey', 2000);
      check(RegExp(r'^[!-~]{12,2000}$').hasMatch(token));
      final client = kms.KMS(region: region);
      try {
        final cipher = await client.encrypt(
          keyId: key!,
          encryptionContext: context(provider),
          plaintext: utf8.encode(token),
        );
        await sql(
          tx,
          r'INSERT INTO ai_credentials VALUES($1,$2,$3,$4,now()) ON CONFLICT(org_id,subject_hash,provider) DO UPDATE SET ciphertext=EXCLUDED.ciphertext,updated_at=now()',
          [...params, base64Encode(cipher.ciphertextBlob!)],
        );
        return {'status': 'connected'};
      } finally {
        client.close();
      }
    }
    check(
      path == '/ai/claude/refine' &&
          method == 'POST' &&
          ['OWNER', 'ADMIN', 'DEVELOPER'].contains(actor['role']),
      403,
      'FORBIDDEN',
    );
    final prompt = field(data, 'prompt', 2000);
    if (w['demo'])
      return {
        'prompt': 'Demo · Decorative background without UI or text. $prompt',
      };
    final result = await invoke(
      'https://api.anthropic.com/v1/messages',
      {
        'x-api-key': await credential(provider),
        'anthropic-version': '2023-06-01',
      },
      {
        'model': model['model'],
        'max_tokens': 240,
        'system': 'Refine the visual background prompt. Exclude text, interfaces, and feature claims.',
        'messages': [
          {'role': 'user', 'content': prompt},
        ],
      },
    );
    return {'prompt': result['content'].first['text']};
  }

  Future<String> credential(String provider) async {
    check(configured, 503, 'AI_KEYS_DISABLED');
    final rows = await sql(
      tx,
      r'SELECT ciphertext FROM ai_credentials WHERE org_id=$1 AND subject_hash=$2 AND provider=$3',
      [w['id'], user, provider],
    );
    check(rows.isNotEmpty, 422, 'AI_KEY_REQUIRED');
    final client = kms.KMS(region: region);
    try {
      final result = await client.decrypt(
        ciphertextBlob: base64Decode(rows.first[0] as String),
        keyId: key,
        encryptionContext: context(provider),
      );
      return utf8.decode(result.plaintext!);
    } finally {
      client.close();
    }
  }

  Future<Json> invoke(
    String url,
    Map<String, String> headers,
    Json payload,
  ) async {
    final request = http.Request('POST', Uri.parse(url));
    request.headers.addAll({'Content-Type': 'application/json', ...headers});
    request.body = jsonEncode(payload);
    return await remoteJson(request, limit: 16777216, seconds: 120);
  }

  Future<Uint8List?> art(String provider, String prompt, bool wide) async {
    final model = lookup(mediaCatalog['providers'], 'id', provider);
    check(model?['image'] == true, 422, 'IMAGE_PROVIDER');
    if (w['demo']) return null;
    final secret = await credential(provider);
    final description =
        'Decorative background only. No device, UI, logos, text or claims. $prompt';
    if (provider == 'gemini') {
      final json = await invoke(
        'https://generativelanguage.googleapis.com/v1beta/models/${model!['model']}:generateContent',
        {'x-goog-api-key': secret},
        {
          'contents': [
            {
              'parts': [
                {'text': description},
              ],
            },
          ],
          'generationConfig': {
            'responseModalities': ['IMAGE'],
          },
        },
      );
      for (final candidate in json['candidates']) {
        for (final part in candidate['content']['parts']) {
          final encoded = (part['inlineData'] ?? part['inline_data'])?['data'];
          if (encoded != null) return base64Decode(encoded);
        }
      }
      throw Problem(502, 'AI_EMPTY');
    }
    final open = provider == 'openai';
    final json = await invoke(
      open
          ? 'https://api.openai.com/v1/images/generations'
          : 'https://api.x.ai/v1/images/generations',
      {'Authorization': 'Bearer $secret'},
      {
        'model': model!['model'],
        'n': 1,
        'prompt': description,
        if (open) ...{
          'size': wide ? '1536x1024' : '1024x1536',
          'output_format': 'png',
        } else ...{
          'response_format': 'b64_json',
          'aspect_ratio': wide ? '3:2' : '2:3',
        },
      },
    );
    return base64Decode(json['data'].first['b64_json']);
  }

  Future<Json> render(Json p, Json body, String requestKey) async {
    final slot = lookup(mediaCatalog['slots'], 'id', body['slotId']);
    final width = body['width'], height = body['height'];
    check(
      slot != null &&
          slot['rawOnly'] != true &&
          width is int &&
          height is int &&
          acceptsSlot(slot, width, height),
      422,
      'SCREENSHOT_DIMENSIONS',
    );
    final source = lookup(w['files'], 'id', body['sourceId']);
    check(
      source != null &&
          source['projectId'] == p['id'] &&
          source['inspection'] == 'IMAGE_VERIFIED' &&
          source['screenshot'] == null,
      422,
      'CAPTURE_REQUIRED',
    );
    final provider = field(body, 'provider'),
        prompt = field(body, 'prompt', 2000);
    check(
      requestKey.length >= 8 && requestKey.length <= 128 && prompt.length >= 3,
    );
    final uid = w['id'];
    final params = [uid, user, requestKey],
        digest = stableHash([p['id'], body]);
    final prior = await sql(
      tx,
      r'SELECT digest,result FROM ai_screenshot_jobs WHERE org_id=$1 AND subject_hash=$2 AND request_key=$3',
      params,
    );
    if (prior.isNotEmpty) {
      check(
        prior.first[0] == digest && prior.first[1] != null,
        409,
        'JOB_EXISTS',
      );
      return prior.first[1] as Json;
    }
    final count = await sql(
      tx,
      r"""SELECT count(*) FROM ai_screenshot_jobs WHERE org_id=$1 AND subject_hash=$2 AND created_at>now()-interval '24 hours'""",
      [uid, user],
    );
    check((count.first[0] as int) < 100, 429, 'LIMIT');
    final input = await (await openBlob(
      w,
      source!['id'],
    )).fold(BytesBuilder(copy: false), (acc, v) => acc..add(v));
    final capture = input.takeBytes();
    final bg = await art(provider, prompt, width > height);
    final bytes = await Isolate.run(
      () => composeCapture(capture, bg, width, height),
    );
    check(bytes.length <= 8388608, 422, 'SCREENSHOT_SIZE');
    final fid = id();
    await objects.create(recursive: true);
    final file = await File('${objects.path}/$fid').writeAsBytes(bytes);
    await persistBlob(w, fid, file, 'image/png');
    final record = {
      'id': fid,
      'projectId': p['id'],
      'name': '${w['demo'] ? 'demo-' : ''}${slot!['id']}-$fid.png',
      'kind': 'asset',
      'format': 'PNG',
      'media': 'image/png',
      'alpha': false,
      'bytes': bytes.length,
      'width': width,
      'height': height,
      'sha256': sha256.convert(bytes).toString(),
      'inspection': 'IMAGE_VERIFIED',
      'createdAt': now(),
      'screenshot': {
        'sourceId': source['id'],
        'slotId': slot['id'],
        'provider': provider,
        'demo': w['demo'],
      },
    };
    w['files'].add(record);
    await sql(
      tx,
      r"""INSERT INTO ai_screenshot_jobs(org_id,subject_hash,request_key,digest,state,result) VALUES($1,$2,$3,$4,'DONE',$5)""",
      [...params, digest, record],
    );
    return record;
  }

  Json review(Json p, Json data) {
    check(data['revision'] == p['revision'], 409, 'STALE_REVISION');
    final slot = lookup(mediaCatalog['slots'], 'id', data['slotId']),
        asset = lookup(w['files'], 'id', data['assetId']);
    check(
      slot != null &&
          asset != null &&
          asset['projectId'] == p['id'] &&
          asset['inspection'] == 'IMAGE_VERIFIED' &&
          asset['alpha'] == false &&
          asset['bytes'] <= 8388608 &&
          acceptsSlot(slot, asset['width'], asset['height']) &&
          data['confirmedCapture'] == true &&
          p['listing'][data['locale']] != null,
      422,
      'SCREENSHOT_CONSTRAINT',
    );
    check(
      asset!['screenshot'] == null ||
          slot!['rawOnly'] != true &&
              asset['screenshot']['slotId'] == slot['id'],
      422,
      'RAW_CAPTURE_REQUIRED',
    );
    final group = (w['assignments'] as List).where(
      (a) => a['projectId'] == p['id'] && a['slot'] == slot!['id'],
    );
    if (slot!['id'] == 'APPLE_WATCH')
      for (final row in group) {
        final other = lookup(w['files'], 'id', row['assetId']);
        check(
          other?['width'] == asset['width'] &&
              other?['height'] == asset['height'],
          422,
          'WATCH_SIZE',
        );
      }
    final rows = group.where((a) => a['locale'] == data['locale']);
    check(
      rows.length < slot['maximum'] &&
          !rows.any((a) => a['assetId'] == asset['id']),
      422,
      'SCREENSHOT_COUNT',
    );
    final entry = {
      'projectId': p['id'],
      'assetId': asset['id'],
      'locale': data['locale'],
      'slot': slot['id'],
      'store': slot['store'],
      'order': rows.length,
      'reviewedAt': now(),
    };
    w['assignments'].add(entry);
    p['revision']++;
    return entry;
  }
}
