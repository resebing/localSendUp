import 'dart:async';

import 'package:localsend_app/util/native/channel/receiver_channel.dart';
import 'package:refena_flutter/refena_flutter.dart';

final receiverSettingsProvider = NotifierProvider<ReceiverSettingsNotifier, ReceiverSettings>((ref) => ReceiverSettingsNotifier());

class ReceiverSettingsNotifier extends Notifier<ReceiverSettings> {
  @override
  ReceiverSettings init() {
    unawaited(reload());
    return ReceiverSettings.defaults;
  }

  Future<void> reload() async {
    state = await loadReceiverSettingsAndroid();
  }

  Future<void> set(ReceiverSetting setting, bool value) async {
    state = state.withValue(setting, value);
    await saveReceiverSettingAndroid(setting, value);
  }
}
