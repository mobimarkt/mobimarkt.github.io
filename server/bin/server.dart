import 'dart:io';

import 'package:postgres/postgres.dart';
import 'package:shelf/shelf_io.dart';
import 'package:mobimarkt_server/service.dart';

Future<void> main() async {
  final env = Platform.environment;
  final db = Pool.withUrl(env['DATABASE_URL']!);
  final app = Service(
    db,
    env['MOBIMARKT_ORIGIN']!,
    env['MOBIMARKT_DEMO'] == '1',
    env: env,
    web: env['MOBIMARKT_WEB_ROOT'] ?? '../client/build/web',
  );
  await migrate(db);
  Future<void> work() async {
    while (true) {
      try {
        if (await processNext(db, app.demo)) continue;
      } catch (e) {
        stderr.writeln('Worker failed: ${e.runtimeType}');
      }
      await Future<void>.delayed(const Duration(seconds: 2));
    }
  }

  work();
  await serve(
    app.handle,
    env['MOBIMARKT_BIND'] ?? '127.0.0.1',
    int.parse(env['PORT'] ?? '8180'),
  );
}
