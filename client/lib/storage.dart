import 'package:shared_preferences/shared_preferences.dart';

const _key = 'mobimarkt.plans.v1';
Future<String?> readPlans() => SharedPreferencesAsync().getString(_key);
Future<void> writePlans(String? old, String next) async {
  if (await readPlans() != old) {
    throw StateError('Plans changed. Reopen before saving.');
  }
  await SharedPreferencesAsync().setString(_key, next);
}

void postForm(String action, Map<String, String> fields) =>
    throw UnsupportedError('Browser required');
