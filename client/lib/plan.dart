import 'dart:convert';

typedef Json = Map<String, dynamic>;

class Catalog {
  final List stores;
  final List prices;
  Catalog(Json data) : stores = data['stores'], prices = data['prices'];
  Iterable<Json> workflows(bool turkish) =>
      stores.map((pair) => pair[turkish ? 1 : 0] as Json);
  List<String> formats(String id) => switch (id) {
    'GOOGLE_PLAY' || 'HUAWEI_APPGALLERY' || 'SAMSUNG_GALAXY' => ['AAB', 'APK'],
    'APPLE_APP_STORE' => ['IPA'],
    _ => ['APK'],
  };
}

Json release(String version, String notes) => {
  'version': version,
  'notes': notes,
  'answers': <String, dynamic>{},
};
Json newApp(
  String id,
  String name,
  String android,
  String ios,
  List<String> destinations,
) => {
  'id': id,
  'name': name,
  'android': android,
  'ios': ios,
  'destinations': destinations,
  'plan': {
    'revision': 0,
    'setup': <String, dynamic>{},
    'releases': [release('1.0.0', '')],
  },
};

class Library {
  final Json data;
  Library(this.data);
  List get apps => data['apps'];
  Json get app => apps.firstWhere((a) => a['id'] == data['active']);
  Json get plan => app['plan'];
  List get releases => plan['releases'];

  factory Library.load(String? raw) {
    if (raw == null) {
      final demo = newApp(
        'sample',
        'Studio Notes',
        'com.example.studionotes',
        'com.example.studionotes',
        [],
      )..['demo'] = true;
      demo['plan']['setup']['GOOGLE_PLAY'] = {
        for (final id in [
          'access',
          'ads',
          'privacy',
          'audience',
          'category',
          'rating',
          'listing',
        ])
          id: {
            'complete': true,
            'fields': switch (id) {
              'privacy' => ['https://example.org/privacy'],
              'audience' => ['18+'],
              'category' => ['Productivity', 'support@example.org'],
              'rating' => ['4+'],
              'listing' => [
                'Studio Notes',
                'Organize your ideas',
                'Take notes and keep your ideas together.',
              ],
              _ => ['no'],
            },
          },
      };
      return Library({
        'active': 'sample',
        'apps': [demo],
      });
    }
    final lib = Library(jsonDecode(raw));
    for (final a in lib.apps) {
      final p = a['plan'] ??= <String, dynamic>{};
      p['setup'] ??= <String, dynamic>{};
      p['releases'] ??= [release('1.0.0', '')];
      final versions = <String>{};
      for (final r in p['releases']) {
        r['answers'] ??= <String, dynamic>{};
        if (!versions.add(r['version']) || versions.last.trim().isEmpty) {
          throw const FormatException();
        }
      }
      if (versions.isEmpty || versions.length > 100) {
        throw const FormatException();
      }
    }
    lib.app;
    return lib;
  }

  void addRelease(String version, String notes) {
    if (version.trim().isEmpty ||
        version.length > 40 ||
        notes.length > 3000 ||
        releases.length >= 100 ||
        releases.any((r) => r['version'] == version)) {
      throw const FormatException(
        'Check the version and notes. Versions must be unique.',
      );
    }
    releases.insert(0, release(version, notes));
  }

  Json answers(int index, bool setup) =>
      setup ? plan['setup'] : releases[index]['answers'];
  Json? answer(int index, String store, bool setup, String key) =>
      answers(index, setup)[store]?[key];
  void setAnswer(
    int index,
    String store,
    bool setup,
    String key,
    List<String> fields,
    bool complete,
  ) {
    final entry = answers(index, setup)[store] ??= <String, dynamic>{};
    entry[key] = {'fields': fields, 'complete': complete};
  }
}
