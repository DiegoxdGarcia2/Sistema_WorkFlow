import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';
import 'package:bpm_mobile_client/core/models/tramite_model.dart';
import 'package:bpm_mobile_client/features/sync/sync_worker.dart';
import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive/hive.dart';

class _SyncMockAdapter implements HttpClientAdapter {
  int Function(RequestOptions options) statusResolver;

  _SyncMockAdapter(this.statusResolver);

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    final code = statusResolver(options);
    return ResponseBody.fromString(
      jsonEncode({'status': code}),
      code,
      headers: {
        Headers.contentTypeHeader: ['application/json'],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}

void main() {
  late Directory tempDir;
  late Box<TramiteModel> tramitesBox;

  setUpAll(() async {
    tempDir = await Directory.systemTemp.createTemp('smartflow_sync_test_');
    Hive.init(tempDir.path);
    if (!Hive.isAdapterRegistered(0)) {
      Hive.registerAdapter(TramiteModelAdapter());
    }
    tramitesBox = await Hive.openBox<TramiteModel>('tramites_box');
  });

  setUp(() async {
    await tramitesBox.clear();
  });

  tearDownAll(() async {
    await Hive.close();
    if (tempDir.existsSync()) {
      await tempDir.delete(recursive: true);
    }
  });

  TramiteModel buildDraft(String offlineId) {
    return TramiteModel(
      politicaId: 'pol-1',
      tenantId: 'tenant-1',
      clienteId: 'cli-1',
      documentoCliente: '123456',
      clienteNombre: 'Diego Test',
      offlineId: offlineId,
      usuarioId: 'user-1',
      syncStatus: 'PENDING',
    );
  }

  test('marca syncStatus = ERROR tras 3 fallos consecutivos 503', () async {
    final draft = buildDraft('off-fail-1');
    await tramitesBox.add(draft);

    final dio = Dio(BaseOptions(baseUrl: 'https://api.smartflow.example/api'));
    dio.httpClientAdapter = _SyncMockAdapter((_) => 503);

    final worker = SyncWorker(dio, retryDelayBuilder: (_) => Duration.zero);
    await worker.pushPendingTramites();

    final stored = tramitesBox.values.first;
    expect(stored.syncStatus, 'ERROR');
  });

  test('retryFailedTramite reintenta un tramite ERROR y lo pasa a SYNCED en 201', () async {
    final draft = buildDraft('off-retry-1')..syncStatus = 'ERROR';
    await tramitesBox.add(draft);

    final dio = Dio(BaseOptions(baseUrl: 'https://api.smartflow.example/api'));
    dio.httpClientAdapter = _SyncMockAdapter((opts) {
      if (opts.path.contains('/tramites/mis-tramites')) return 200;
      if (opts.path.contains('/tramites/sync')) return 500;
      return 201;
    });

    final worker = SyncWorker(dio, retryDelayBuilder: (_) => Duration.zero);
    await worker.retryFailedTramite(draft);

    final stored = tramitesBox.values.first;
    expect(stored.syncStatus, 'SYNCED');
  });

  test('discardFailedTramite elimina de Hive el borrador fallido', () async {
    final draft = buildDraft('off-discard-1')..syncStatus = 'ERROR';
    await tramitesBox.add(draft);
    expect(tramitesBox.length, 1);

    final dio = Dio(BaseOptions(baseUrl: 'https://api.smartflow.example/api'));
    final worker = SyncWorker(dio, retryDelayBuilder: (_) => Duration.zero);
    await worker.discardFailedTramite(draft);

    expect(tramitesBox.isEmpty, isTrue);
  });

  test('pullTramites preserva politicaId real y resuelve politicaNombre en cache', () async {
    final dio = Dio(BaseOptions(baseUrl: 'https://api.smartflow.example/api'));
    dio.httpClientAdapter = _SyncMockAdapterWithBody((opts) {
      if (opts.path.contains('/tramites/mis-tramites')) {
        return (
          200,
          [
            {
              'tramite': {
                'id': 'tram-1',
                'politicaId': 'pol-real-uuid-123',
                'politicaNombre': 'Licencia Ambiental',
                'clienteId': 'cli-1',
                'tenantId': 't1',
                'documentoCliente': '123456',
                'clienteNombre': 'Diego Test',
                'estado': 'EN_PROGRESO',
              },
            },
          ],
        );
      }
      return (404, {'error': 'not found'});
    });

    final worker = SyncWorker(dio, retryDelayBuilder: (_) => Duration.zero);
    await worker.pullTramites();

    expect(tramitesBox.length, 1);
    final stored = tramitesBox.values.first;
    expect(stored.politicaId, 'pol-real-uuid-123');
    expect(worker.resolvePolicyDisplayName(stored.politicaId), 'Licencia Ambiental');
  });

  test('getCachedPoliticas retorna lista vacia cuando no hay cache offline', () {
    final dio = Dio(BaseOptions(baseUrl: 'https://api.smartflow.example/api'));
    final worker = SyncWorker(dio, retryDelayBuilder: (_) => Duration.zero);
    expect(worker.getCachedPoliticas(), isEmpty);
  });
}

class _SyncMockAdapterWithBody implements HttpClientAdapter {
  final (int, dynamic) Function(RequestOptions options) resolver;

  _SyncMockAdapterWithBody(this.resolver);

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    final (code, body) = resolver(options);
    return ResponseBody.fromString(
      jsonEncode(body),
      code,
      headers: {
        Headers.contentTypeHeader: ['application/json'],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}
