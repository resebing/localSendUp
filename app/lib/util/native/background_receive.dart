import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:localsend_app/gen/strings.g.dart';
import 'package:localsend_app/provider/persistence_provider.dart';
import 'package:localsend_isolates/util/transfer_notification.dart';
import 'package:logging/logging.dart';
import 'package:refena_flutter/refena_flutter.dart';

final _logger = Logger('BackgroundReceive');

const _channel = MethodChannel('org.localsend.localsend_app/background_receive');

/// Whether the Android activity is currently on screen.
/// Incoming requests only raise a notification while this is false.
bool backgroundReceiveAppVisible = true;

final backgroundReceiveProvider = NotifierProvider<BackgroundReceiveSettings, bool>((ref) {
  return BackgroundReceiveSettings(ref.read(persistenceProvider));
});

class BackgroundReceiveSettings extends PureNotifier<bool> {
  final PersistenceService _persistence;

  BackgroundReceiveSettings(this._persistence);

  @override
  bool init() => _persistence.isBackgroundReceiveEnabled();

  Future<void> setEnabled(bool enabled) async {
    await _persistence.setBackgroundReceiveEnabled(enabled);
    state = enabled;
  }
}

/// Starts or stops the idle foreground service that keeps the receive server alive.
Future<void> syncBackgroundReceive({required Ref ref, required bool serverRunning}) async {
  if (defaultTargetPlatform != TargetPlatform.android) {
    return;
  }

  final enabled = ref.read(backgroundReceiveProvider);
  if (!serverRunning || !enabled) {
    TransferNotification.clearIdle();
    await cancelIncomingTransferNotification();
    return;
  }

  TransferNotification.setIdle(
    title: t.settingsTab.receive.backgroundReceiveIdleTitle,
    text: t.settingsTab.receive.backgroundReceiveIdleText,
  );
}

/// Shows a system notification for a request that arrived while the app was not visible.
/// The request is not accepted here; the user still confirms it in the app.
Future<void> notifyIncomingTransfer({required String senderAlias, required int fileCount}) async {
  if (defaultTargetPlatform != TargetPlatform.android || backgroundReceiveAppVisible) {
    return;
  }

  try {
    await _channel.invokeMethod<void>('showIncomingRequest', {
      'title': t.settingsTab.receive.backgroundReceiveRequestTitle,
      'text': t.settingsTab.receive.backgroundReceiveRequestText(
        sender: sanitizeNotificationAlias(senderAlias),
        count: fileCount,
      ),
    });
  } catch (e) {
    _logger.warning('Could not show the incoming transfer notification', e);
  }
}

Future<void> cancelIncomingTransferNotification() async {
  if (defaultTargetPlatform != TargetPlatform.android) {
    return;
  }

  try {
    await _channel.invokeMethod<void>('cancelIncomingRequest');
  } catch (e) {
    _logger.warning('Could not cancel the incoming transfer notification', e);
  }
}

/// Keeps a peer-supplied alias from breaking the notification text.
String sanitizeNotificationAlias(String alias) {
  final cleaned = alias.replaceAll(RegExp(r'[\u0000-\u001F\u007F]'), ' ').trim();
  if (cleaned.isEmpty) {
    return 'LocalSend';
  }
  if (cleaned.length <= 40) {
    return cleaned;
  }
  return cleaned.substring(0, 40);
}
