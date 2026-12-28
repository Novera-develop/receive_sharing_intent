import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

const _pluginPath =
    'android/src/main/kotlin/com/kasem/receive_sharing_intent/ReceiveSharingIntentPlugin.kt';
const _newIntent = 'handleIntent(intent)';
const _files = 'deliverMedia(getMediaUris(intent))';
const _url = 'deliverMedia(value)';
const _text = 'deliverText(intent.getStringExtra(Intent.EXTRA_TEXT))';
const _bufferMedia = 'initialMedia = if (sink == null) value else null';
const _bufferText = 'initialText = if (sink == null) value else null';

void main() {
  test('Android buffers only the latest share without a matching listener', () {
    final plugin = File(_pluginPath).readAsStringSync();
    for (final call in [_newIntent, _files, _url, _text]) {
      expect(plugin, contains(call));
    }
    expect(
      plugin,
      stringContainsInOrder([
        'val sink = eventSinkMedia',
        'initialText = null',
        _bufferMedia,
        'sink?.success(value?.toString())',
      ]),
    );
    expect(
      plugin,
      stringContainsInOrder([
        'val sink = eventSinkText',
        'initialMedia = null',
        _bufferText,
        'sink?.success(value)',
      ]),
    );
  });
}
