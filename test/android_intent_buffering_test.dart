import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

const _pluginPath =
    'android/src/main/kotlin/com/kasem/receive_sharing_intent/ReceiveSharingIntentPlugin.kt';

void main() {
  test('Android reserves initial shares before dispatching work', () {
    final plugin = File(_pluginPath).readAsStringSync();
    expect(plugin, contains('Executors.newSingleThreadExecutor()'));
    expect(plugin, contains('Handler(Looper.getMainLooper())'));
    expect(
      plugin,
      stringContainsInOrder([
        'Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY',
        '!snapshot.hasExtra(Intent.EXTRA_STREAM)',
        'owner.begin(kind, sink(kind) != null)',
        'worker.execute {',
        'readMedia(context, snapshot, copies)',
        'main.post {',
        'owner.complete(ticket, value',
      ]),
    );
    expect(
        plugin, contains('inbox.read(ShareInbox.Kind.MEDIA, result::success)'));
    expect(
        plugin, contains('inbox.read(ShareInbox.Kind.TEXT, result::success)'));
    expect(plugin, contains('inbox.reset()'));
    expect(plugin, contains('handleIntent(intent)'));
  });
}
