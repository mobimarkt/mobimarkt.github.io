import 'package:web/web.dart' as web;

String get _key => 'mobimarkt.plans.v1:${Uri.base.path}';
Future<String?> readPlans() async => web.window.localStorage.getItem(_key);
Future<void> writePlans(String? old, String next) async {
  final store = web.window.localStorage;
  if (store.getItem(_key) != old) {
    throw StateError('Plans changed in another tab. Reload before saving.');
  }
  store.setItem(_key, next);
}

void postForm(String action, Map<String, String> fields) {
  final form = web.HTMLFormElement()
    ..method = 'POST'
    ..action = action;
  for (final e in fields.entries) {
    form.appendChild(
      web.HTMLInputElement()
        ..type = 'hidden'
        ..name = e.key
        ..value = e.value,
    );
  }
  web.document.body!.appendChild(form);
  form.submit();
  form.remove();
}
