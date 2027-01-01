import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:localsend_app/model/state/server/receive_session_state.dart';
import 'package:localsend_isolates/model/session_status.dart';
import 'package:logging/logging.dart';

final _logger = Logger('ReceiverChannel');

const _channel = MethodChannel('org.localsend.localsend_app/receiver');
const _localsendChannel = MethodChannel('org.localsend.localsend_app/localsend');

/// Shows a notification for a request that waits while the app is not in the foreground.
Future<void> notifyIncomingRequestAndroid({required String title, required String text, String? message}) async {
  if (defaultTargetPlatform != TargetPlatform.android) {
    return;
  }
  if (WidgetsBinding.instance.lifecycleState == AppLifecycleState.resumed) {
    return;
  }
  try {
    await _channel.invokeMethod('notifyIncomingRequest', {
      'title': sanitizeNotificationText(title, 80),
      'text': sanitizeNotificationText(text, 180),
      'message': message,
    });
  } catch (e) {
    _logger.warning('Could not show the incoming request', e);
  }
}

enum ReceivePhase {
  idle,
  waiting,
  receiving
  ;

  static ReceivePhase of(SessionStatus? status) => switch (status) {
    SessionStatus.waiting => ReceivePhase.waiting,
    SessionStatus.sending => ReceivePhase.receiving,
    _ => ReceivePhase.idle,
  };
}

ReceivePhase _lastPhase = ReceivePhase.idle;

void reportReceivePhaseAndroid(SessionStatus? status) {
  if (defaultTargetPlatform != TargetPlatform.android) {
    return;
  }
  final phase = ReceivePhase.of(status);
  if (phase == _lastPhase) {
    return;
  }
  _lastPhase = phase;
  unawaited(
    _channel.invokeMethod('sessionPhase', {'phase': phase.name}).catchError((Object e) {
      _logger.warning('Could not report the receive phase', e);
      return null;
    }),
  );
}

Future<bool> requestNotificationPermissionAndroid() async {
  try {
    return await _localsendChannel.invokeMethod<bool>('requestNotificationPermission') ?? false;
  } catch (e) {
    _logger.warning('Could not request the notification permission', e);
    return false;
  }
}

/// How many files a session received when [next] is the moment it completed, else null.
int? completedFileCount(ReceiveSessionState? prev, ReceiveSessionState? next) {
  if (next == null || next.status != SessionStatus.finished || next.isMessageRequest) {
    return null;
  }
  if (prev == null || prev.sessionId != next.sessionId || prev.status == SessionStatus.finished) {
    return null;
  }
  return next.files.values.where((f) => f.desiredName != null).length;
}

Future<void> notifyReceivedAndroid({required String sender, required int count}) async {
  if (defaultTargetPlatform != TargetPlatform.android) {
    return;
  }
  try {
    await _channel.invokeMethod('notifyReceived', {
      'title': sanitizeNotificationText(sender, 80),
      'text': count == 1 ? '1 file received' : '$count files received',
    });
  } catch (e) {
    _logger.warning('Could not show the received files', e);
  }
}

enum ReceiverSetting {
  background,
  boot,
  keepAwake,
  notifyReceived,
  requestActions,
  favoritesFirst,
}

class ReceiverSettings {
  final Map<ReceiverSetting, bool> _values;

  const ReceiverSettings._(this._values);

  static const defaults = ReceiverSettings._({
    ReceiverSetting.background: true,
    ReceiverSetting.boot: true,
    ReceiverSetting.keepAwake: false,
    ReceiverSetting.notifyReceived: true,
    ReceiverSetting.requestActions: false,
    ReceiverSetting.favoritesFirst: false,
  });

  factory ReceiverSettings.fromMap(Map<Object?, Object?>? map) {
    return ReceiverSettings._({
      for (final entry in defaults._values.entries) entry.key: map?[entry.key.name] is bool ? map![entry.key.name]! as bool : entry.value,
    });
  }

  bool operator [](ReceiverSetting setting) => _values[setting]!;

  ReceiverSettings withValue(ReceiverSetting setting, bool value) => ReceiverSettings._({..._values, setting: value});

  @override
  bool operator ==(Object other) => other is ReceiverSettings && mapEquals(_values, other._values);

  @override
  int get hashCode => Object.hashAll(_values.entries.map((e) => Object.hash(e.key, e.value)));
}

Future<ReceiverSettings> loadReceiverSettingsAndroid() async {
  if (defaultTargetPlatform != TargetPlatform.android) {
    return ReceiverSettings.defaults;
  }
  try {
    return ReceiverSettings.fromMap(await _channel.invokeMethod<Map<Object?, Object?>>('getSettings'));
  } catch (e) {
    _logger.warning('Could not read the receiver settings', e);
    return ReceiverSettings.defaults;
  }
}

Future<void> saveReceiverSettingAndroid(ReceiverSetting setting, bool value) async {
  if (defaultTargetPlatform != TargetPlatform.android) {
    return;
  }
  try {
    await _channel.invokeMethod('setSetting', {'key': setting.name, 'value': value});
  } catch (e) {
    _logger.warning('Could not save the receiver setting', e);
  }
}

Future<bool> isIgnoringBatteryOptimizationsAndroid() async {
  try {
    return await _channel.invokeMethod<bool>('isIgnoringBatteryOptimizations') ?? false;
  } catch (e) {
    _logger.warning('Could not read the battery optimisation state', e);
    return false;
  }
}

Future<void> requestIgnoreBatteryOptimizationsAndroid() async {
  try {
    await _channel.invokeMethod('requestIgnoreBatteryOptimizations');
  } catch (e) {
    _logger.warning('Could not open the battery optimisation dialog', e);
  }
}

enum LaunchAction {
  openHistory('org.localsend.localsend_app.action.OPEN_HISTORY'),
  sendClipboard('org.localsend.localsend_app.action.SEND_CLIPBOARD')
  ;

  final String intentAction;

  const LaunchAction(this.intentAction);

  static LaunchAction? fromIntentAction(String? action) {
    for (final value in values) {
      if (value.intentAction == action) {
        return value;
      }
    }
    return null;
  }
}

Future<LaunchAction?> takeLaunchActionAndroid() async {
  try {
    return LaunchAction.fromIntentAction(await _channel.invokeMethod<String>('takeLaunchAction'));
  } catch (e) {
    _logger.warning('Could not read the launch action', e);
    return null;
  }
}

void setReceiverCallsHandler({
  required Future<void> Function(bool accept) onDecide,
  required Future<void> Function() onLaunchAction,
}) {
  _channel.setMethodCallHandler((call) async {
    switch (call.method) {
      case 'decide':
        await onDecide((call.arguments as Map<Object?, Object?>)['accept'] == true);
      case 'launchAction':
        await onLaunchAction();
    }
  });
}

String sanitizeNotificationText(String value, int max) {
  final cleaned = value.replaceAll(RegExp(r'[\u0000-\u001F\u007F]'), ' ').trim();
  if (cleaned.isEmpty) {
    return 'LocalSend';
  }
  if (cleaned.length <= max) {
    return cleaned;
  }
  return cleaned.substring(0, max);
}
