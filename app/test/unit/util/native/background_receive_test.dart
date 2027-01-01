import 'package:localsend_app/util/native/background_receive.dart';
import 'package:test/test.dart';

void main() {
  test('keeps a normal sender name', () {
    expect(sanitizeNotificationAlias('客厅的手机'), '客厅的手机');
  });

  test('drops control characters and falls back when nothing remains', () {
    expect(sanitizeNotificationAlias('  \n\t  '), 'LocalSend');
    expect(sanitizeNotificationAlias('Desk\u0000top'), 'Desk top');
  });

  test('caps a long sender name', () {
    final alias = 'a' * 60;
    expect(sanitizeNotificationAlias(alias), 'a' * 40);
  });
}
