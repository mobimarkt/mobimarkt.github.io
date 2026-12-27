import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:http/http.dart' as http;

import 'plan.dart';

class Failure implements Exception {
  final String code, message;
  Failure(this.code, this.message);
  @override
  String toString() => message;
}

String originFor(String input) {
  final url = Uri.parse(input.trim());
  if (!url.hasAuthority ||
      url.host.isEmpty ||
      url.userInfo.isNotEmpty ||
      url.authority.contains('@') ||
      url.hasQuery ||
      url.hasFragment ||
      (url.path != '' && url.path != '/') ||
      url.host.replaceFirst(RegExp(r'\.$'), '') == 'mobimarkt.github.io' ||
      (url.scheme != 'https' &&
          !(kDebugMode && url.scheme == 'http' && url.host == '10.0.2.2'))) {
    throw const FormatException(
      'Enter the HTTPS origin of your private console.',
    );
  }
  return url.origin;
}

class MobileApi {
  final String origin;
  final http.Client client;
  String? _token;
  MobileApi(String url, {http.Client? transport})
    : origin = originFor(url),
      client = transport ?? http.Client();
  void close() {
    _token = null;
    client.close();
  }

  Future<dynamic> request(
    String path, {
    String method = 'GET',
    Json? body,
    int? revision,
    String? key,
  }) async {
    final req = http.Request(method, Uri.parse('$origin/api/mobile/v1$path'))
      ..followRedirects = false;
    req.headers.addAll({
      'Accept': 'application/json',
      if (_token != null) 'Authorization': 'Bearer $_token',
      if (revision != null) 'If-Match': '$revision',
      'Idempotency-Key': ?key,
    });
    if (body != null) {
      req.headers['Content-Type'] = 'application/json';
      req.body = jsonEncode(body);
    }
    final res = await client
        .send(req)
        .then(http.Response.fromStream)
        .timeout(const Duration(seconds: 16));
    if (res.statusCode < 200 || res.statusCode >= 300) {
      dynamic error;
      try {
        error = jsonDecode(utf8.decode(res.bodyBytes))['error'];
      } catch (_) {}
      if (res.statusCode == 401) _token = null;
      throw Failure(
        error?['code'] ?? 'HTTP_ERROR',
        error?['message'] ?? 'Request failed (${res.statusCode})',
      );
    }
    return jsonDecode(utf8.decode(res.bodyBytes));
  }

  Future<Json> begin() async {
    final Json pair = await request(
      '/pair/start',
      method: 'POST',
      body: {'deviceName': 'Mobimarkt for ${defaultTargetPlatform.name}'},
    );
    if (pair['verificationUri'] != '$origin/mobile/connect') {
      throw const FormatException('Unexpected verification URL.');
    }
    return pair;
  }

  Future<void> poll(Json pair) async {
    final limit = DateTime.now().add(Duration(seconds: pair['expiresIn']));
    var interval = pair['interval'] as int;
    while (DateTime.now().isBefore(limit)) {
      await Future<void>.delayed(Duration(seconds: interval));
      try {
        final session = await request(
          '/pair/poll',
          method: 'POST',
          body: {'deviceCode': pair['deviceCode']},
        );
        _token = session['accessToken'];
        return;
      } on Failure catch (e) {
        if (e.code == 'APPROVAL_PENDING') continue;
        if (['SLOW_DOWN', 'RATE_LIMITED'].contains(e.code)) {
          interval += 5;
          continue;
        }
        rethrow;
      }
    }
    throw Failure('EXPIRED', 'Pairing code expired.');
  }
}
