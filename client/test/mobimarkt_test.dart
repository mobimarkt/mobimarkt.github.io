import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'dart:io';

import 'package:mobimarkt/api.dart';
import 'package:mobimarkt/main.dart';
import 'package:mobimarkt/plan.dart';

void main() {
  test('Keep setup and separate release answers in existing plans', () {
    final lib = Library.load(
      '{"apps":[{"name":"Demo","id":"1","plan":{"releases":[{"version":"1"}]}}],"active":"1"}',
    );
    lib.setAnswer(0, 'GOOGLE_PLAY', true, 'access', ['no'], true);
    lib.setAnswer(0, 'GOOGLE_PLAY', false, 'internal.build', ['22'], true);
    lib.addRelease('2', '');
    expect(lib.answer(0, 'GOOGLE_PLAY', false, 'internal.build'), isNull);
    expect(lib.answer(0, 'GOOGLE_PLAY', true, 'access')!['complete'], true);
    expect(lib.answer(1, 'GOOGLE_PLAY', false, 'internal.build')!['fields'], [
      '22',
    ]);
    expect(() => lib.addRelease('2', ''), throwsFormatException);
  });
  test('Private API origin excludes Pages, paths and credentials', () {
    for (final url in [
      'https://mobimarkt.github.io./',
      'https://a@console.test',
      'https://console.test/a',
      'http://console.test',
      'https://console.test?x',
    ]) {
      expect(() => originFor(url), throwsFormatException);
    }
    expect(originFor('https://example.org/'), 'https://example.org');
  });
  testWidgets('Open public resources and price list at phone width', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final catalog = Catalog(
      jsonDecode(File('assets/catalog.json').readAsStringSync()),
    );
    await tester.pumpWidget(Mobimarkt(catalog, Library.load(null), null));
    await tester.pumpAndSettle();
    for (final label in [
      'Pricing',
      'Documentation',
      'Store readiness',
      'Workflow',
      'Mobile',
    ]) {
      await tester.tap(find.byTooltip('Resources'));
      await tester.pumpAndSettle();
      await tester.tap(find.text(label).last);
      await tester.pumpAndSettle();
      expect(find.text(label), findsOneWidget);
      if (label == 'Pricing') expect(find.text('Team'), findsOneWidget);
      expect(tester.takeException(), isNull);
    }
  });
  testWidgets('Browse console, switch language, inspect app and tasks', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final catalog = Catalog(
      jsonDecode(File('assets/catalog.json').readAsStringSync()),
    );
    expect(catalog.stores.length, 8);
    for (final f in catalog.workflows(false)) {
      expect(f['tracks'].last['id'], 'production');
    }
    await tester.pumpWidget(Mobimarkt(catalog, Library.load(null), null));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Home'));
    await tester.pumpAndSettle();
    expect(find.text('Google Play'), findsOneWidget);
    await tester.tap(find.text('Explore the console'));
    await tester.pumpAndSettle();
    expect(find.text('Studio Notes'), findsOneWidget);
    await tester.tap(find.text('Plan'));
    await tester.pumpAndSettle();
    expect(find.text('Create release'), findsOneWidget);
    await tester.tap(find.text('TR'));
    await tester.pumpAndSettle();
    expect(find.text('Sürüm oluştur'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
