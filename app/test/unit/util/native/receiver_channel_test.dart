import 'package:localsend_app/model/state/server/receive_session_state.dart';
import 'package:localsend_app/model/state/server/receiving_file.dart';
import 'package:localsend_app/util/native/channel/receiver_channel.dart';
import 'package:localsend_isolates/model/device.dart';
import 'package:localsend_isolates/model/dto/file_dto.dart';
import 'package:localsend_isolates/model/file_type.dart';
import 'package:localsend_isolates/model/session_status.dart';
import 'package:test/test.dart';

ReceiveSessionState _session({
  required String id,
  required SessionStatus status,
  String? desiredName,
  bool message = false,
}) {
  return ReceiveSessionState(
    sessionId: id,
    status: status,
    sender: Device.empty,
    senderAlias: 'Desk',
    files: {
      'a': ReceivingFile(
        file: FileDto(
          id: 'a',
          fileName: message ? 'message.txt' : 'photo.jpg',
          size: 12,
          fileType: message ? FileType.text : FileType.image,
          hash: null,
          preview: message ? 'hello' : null,
          metadata: null,
        ),
        token: null,
        desiredName: desiredName,
        path: null,
        savedToGallery: false,
        errorMessage: null,
      ),
    },
    startTime: null,
    endTime: null,
    destinationDirectory: '/tmp',
    cacheDirectory: '/tmp',
    saveToGallery: false,
    createdDirectories: {},
  );
}

void main() {
  test('keeps a normal sender name', () {
    expect(sanitizeNotificationText('客厅的手机', 40), '客厅的手机');
  });

  test('drops control characters and falls back when nothing remains', () {
    expect(sanitizeNotificationText('  \n\t  ', 40), 'LocalSend');
    expect(sanitizeNotificationText('Desk\u0000top', 40), 'Desk top');
  });

  test('caps a long sender name', () {
    expect(sanitizeNotificationText('a' * 60, 40), 'a' * 40);
  });

  test('counts files only when a session just finished', () {
    final waiting = _session(id: '1', status: SessionStatus.waiting);
    final finished = _session(id: '1', status: SessionStatus.finished, desiredName: 'photo.jpg');
    expect(completedFileCount(waiting, finished), 1);
    expect(completedFileCount(finished, finished), isNull);
    expect(completedFileCount(null, finished), isNull);
  });

  test('does not count a text message as a received file', () {
    final waiting = _session(id: '2', status: SessionStatus.waiting, message: true);
    final finished = _session(id: '2', status: SessionStatus.finished, desiredName: 'message.txt', message: true);
    expect(completedFileCount(waiting, finished), isNull);
  });

  test('reads missing native settings as the defaults', () {
    final settings = ReceiverSettings.fromMap({'background': false});
    expect(settings[ReceiverSetting.background], isFalse);
    expect(settings[ReceiverSetting.boot], isTrue);
    expect(settings[ReceiverSetting.requestActions], isFalse);
  });
}
