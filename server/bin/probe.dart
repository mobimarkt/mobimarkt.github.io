import 'dart:io';

Future<void> main() async {
  final client = HttpClient();
  try {
    final req = await client.getUrl(
      Uri.parse(
        'http://127.0.0.1:${Platform.environment['PORT'] ?? 8180}/readyz',
      ),
    );
    final res = await req.close();
    if (res.statusCode != 200) exitCode = 1;
    await res.drain();
  } finally {
    client.close();
  }
}
