import 'dart:async';

import 'package:flutter/material.dart';
import 'package:localsend_app/gen/strings.g.dart';
import 'package:localsend_app/provider/receiver_settings_provider.dart';
import 'package:localsend_app/util/native/channel/receiver_channel.dart';
import 'package:refena_flutter/refena_flutter.dart';

class ReceiverSettingsSection extends StatefulWidget {
  const ReceiverSettingsSection({super.key});

  @override
  State<ReceiverSettingsSection> createState() => _ReceiverSettingsSectionState();
}

class _ReceiverSettingsSectionState extends State<ReceiverSettingsSection> with WidgetsBindingObserver {
  bool? _batteryUnrestricted;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    unawaited(_refresh());
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      unawaited(_refresh());
    }
  }

  Future<void> _refresh() async {
    final unrestricted = await isIgnoringBatteryOptimizationsAndroid();
    if (!mounted) {
      return;
    }
    setState(() => _batteryUnrestricted = unrestricted);
    await context.ref.notifier(receiverSettingsProvider).reload();
  }

  @override
  Widget build(BuildContext context) {
    final ref = context.ref;
    final settings = ref.watch(receiverSettingsProvider);
    final background = settings[ReceiverSetting.background];
    final labels = t.settingsTab.receiver;

    Widget toggle(ReceiverSetting setting, String title, String subtitle, {bool enabled = true}) {
      return SwitchListTile(
        contentPadding: EdgeInsets.zero,
        title: Text(title),
        subtitle: Text(subtitle),
        value: settings[setting],
        onChanged: enabled ? (value) => ref.notifier(receiverSettingsProvider).set(setting, value) : null,
      );
    }

    final theme = Theme.of(context);
    final unrestricted = _batteryUnrestricted;
    return Padding(
      padding: const EdgeInsets.only(bottom: 15),
      child: Card(
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 15, vertical: 15),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(labels.title, style: theme.textTheme.titleMedium),
              const SizedBox(height: 5),
              toggle(ReceiverSetting.background, labels.background, labels.backgroundDescription),
              toggle(
                ReceiverSetting.boot,
                labels.boot,
                labels.bootDescription,
                enabled: background,
              ),
              toggle(
                ReceiverSetting.keepAwake,
                labels.keepAwake,
                labels.keepAwakeDescription,
                enabled: background,
              ),
              ListTile(
                contentPadding: EdgeInsets.zero,
                title: Text(labels.battery),
                subtitle: Text(
                  unrestricted == null
                      ? labels.batteryChecking
                      : unrestricted
                      ? labels.batteryUnrestricted
                      : labels.batteryOptimized,
                ),
                trailing: unrestricted == true
                    ? Icon(Icons.check_circle, color: theme.colorScheme.primary)
                    : FilledButton.tonal(
                        onPressed: requestIgnoreBatteryOptimizationsAndroid,
                        child: Text(labels.batteryOpen),
                      ),
              ),
              const Divider(),
              Text(labels.notifications, style: theme.textTheme.titleMedium),
              const SizedBox(height: 5),
              toggle(ReceiverSetting.notifyReceived, labels.notifyReceived, labels.notifyReceivedDescription),
              toggle(ReceiverSetting.requestActions, labels.requestActions, labels.requestActionsDescription),
              const Divider(),
              Text(labels.sending, style: theme.textTheme.titleMedium),
              const SizedBox(height: 5),
              toggle(ReceiverSetting.favoritesFirst, labels.favoritesFirst, labels.favoritesFirstDescription),
            ],
          ),
        ),
      ),
    );
  }
}
