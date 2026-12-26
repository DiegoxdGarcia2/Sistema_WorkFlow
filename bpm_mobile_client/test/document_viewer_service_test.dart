import 'dart:convert';
import 'dart:typed_data';
import 'package:bpm_mobile_client/features/tramites/document_viewer_service.dart';
import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';

class _TicketAdapter implements HttpClientAdapter {
  final int statusCode;
  final Map<String, dynamic> body;

  _TicketAdapter(this.statusCode, this.body);

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    return ResponseBody.fromString(
      jsonEncode(body),
      statusCode,
      headers: {
        Headers.contentTypeHeader: ['application/json'],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}

void main() {
  const prodApi = 'https://api.smartflow.example/api';

  group('resolveDocumentDownloadUrl', () {
    test('construye URL absoluta con ruta relativa /api/archivos/download sin duplicar /api', () {
      final url = resolveDocumentDownloadUrl(
        {
          'nombre': 'Documento Final.pdf',
          'id': 'tenants/t1/Documento Final.pdf',
          'url': '/api/archivos/download/tenants/t1/Documento Final.pdf',
        },
        apiBaseUrl: prodApi,
      );

      expect(
        url,
        'https://api.smartflow.example/api/archivos/download/tenants/t1/Documento%20Final.pdf',
      );
    });

    test('evita doble encoding en segmentos ya codificados con %20', () {
      final url = resolveDocumentDownloadUrl(
        {
          'nombre': 'Documento Final.pdf',
          'url': '/api/archivos/download/tenants/t1/Documento%20Final.pdf',
        },
        apiBaseUrl: prodApi,
      );

      expect(
        url,
        'https://api.smartflow.example/api/archivos/download/tenants/t1/Documento%20Final.pdf',
      );
      expect(url.contains('%2520'), isFalse);
    });

    test('usa fallback con id cuando url viene vacía', () {
      final url = resolveDocumentDownloadUrl(
        {
          'nombre': 'IMG-20261119-WA0003.jpg',
          'id': 'doc-id-99',
          'url': '',
        },
        apiBaseUrl: prodApi,
      );

      expect(
        url,
        'https://api.smartflow.example/api/archivos/download/doc-id-99',
      );
    });
  });

  group('resolveMimeType e isImageFileName', () {
    test('resuelve MIME correcto por extensión', () {
      expect(resolveMimeType('archivo.pdf'), 'application/pdf');
      expect(resolveMimeType('foto.JPG'), 'image/jpeg');
      expect(resolveMimeType('captura.png'), 'image/png');
      expect(resolveMimeType('contrato.docx'),
          'application/vnd.openxmlformats-officedocument.wordprocessingml.document');
      expect(resolveMimeType('tabla.xlsx'),
          'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet');
      expect(resolveMimeType('respaldo.bin'), 'application/octet-stream');
    });

    test('distingue imágenes de otros documentos', () {
      expect(isImageFileName('IMG-20261119-WA0003.jpg'), isTrue);
      expect(isImageFileName('scan.PNG'), isTrue);
      expect(isImageFileName('vista.webp'), isTrue);
      expect(isImageFileName('Documento_Final.pdf'), isFalse);
      expect(isImageFileName('anexo.docx'), isFalse);
    });
  });

  group('extractDocumentTargetKey, appendDownloadToken y resolveSignedDownloadUrl', () {
    test('extrae la clave target de URL o id y adjunta dl_token correctamente', () {
      expect(
        extractDocumentTargetKey({
          'url': '/api/archivos/download/tenants/t1/Documento%20Final.pdf',
        }),
        'tenants/t1/Documento Final.pdf',
      );
      expect(
        extractDocumentTargetKey({'id': 'tenants/t1/acta.docx', 'url': ''}),
        'tenants/t1/acta.docx',
      );
      expect(
        appendDownloadToken(
          'https://api.smartflow.example/api/archivos/preview/doc.pdf?foo=1',
          'sig_123',
        ),
        'https://api.smartflow.example/api/archivos/preview/doc.pdf?foo=1&dl_token=sig_123',
      );
    });

    test('resolveSignedDownloadUrl solicita download-ticket con dl_token temporal', () async {
      final dio = Dio(BaseOptions(baseUrl: prodApi));
      dio.httpClientAdapter = _TicketAdapter(200, {
        'url': '/api/archivos/preview/tenants/t1/doc.pdf?dl_token=ticket_abc',
        'token': 'ticket_abc',
      });
      final service = DocumentViewerService(dio);

      final signed = await service.resolveSignedDownloadUrl(
        {'id': 'tenants/t1/doc.pdf', 'url': '/api/archivos/download/tenants/t1/doc.pdf'},
        mode: 'preview',
        apiBaseUrl: prodApi,
      );

      expect(
        signed,
        'https://api.smartflow.example/api/archivos/preview/tenants/t1/doc.pdf?dl_token=ticket_abc',
      );
    });

    test('resolveSignedDownloadUrl degrada al fallback si el endpoint falla', () async {
      final dio = Dio(BaseOptions(baseUrl: prodApi));
      dio.httpClientAdapter = _TicketAdapter(500, {'error': 'down'});
      final service = DocumentViewerService(dio);

      final fallback = await service.resolveSignedDownloadUrl(
        {'id': 'doc-9', 'url': '/api/archivos/download/tenants/t1/doc.pdf'},
        mode: 'download',
        apiBaseUrl: prodApi,
      );

      expect(
        fallback,
        'https://api.smartflow.example/api/archivos/download/tenants/t1/doc.pdf',
      );
    });

    test('resolveSignedDownloadUrl lee dlToken cuando url viene ausente', () async {
      final dio = Dio(BaseOptions(baseUrl: prodApi));
      dio.httpClientAdapter = _TicketAdapter(200, {
        'dlToken': 'dl_ticket_xyz',
      });
      final service = DocumentViewerService(dio);

      final signed = await service.resolveSignedDownloadUrl(
        {'id': 'tenants/t1/doc.pdf', 'url': '/api/archivos/download/tenants/t1/doc.pdf'},
        mode: 'preview',
        apiBaseUrl: prodApi,
      );

      expect(
        signed,
        'https://api.smartflow.example/api/archivos/download/tenants/t1/doc.pdf?dl_token=dl_ticket_xyz',
      );
    });

    test('resolveSignedDownloadUrl codifica espacios en signedPathOrUrl sin doble encoding', () async {
      final dio = Dio(BaseOptions(baseUrl: prodApi));
      dio.httpClientAdapter = _TicketAdapter(200, {
        'url': '/api/archivos/preview/tenants/t1/Documento Final.pdf?dl_token=ticket_sp',
      });
      final service = DocumentViewerService(dio);

      final signed = await service.resolveSignedDownloadUrl(
        {'id': 'tenants/t1/Documento Final.pdf', 'url': '/api/archivos/download/tenants/t1/Documento Final.pdf'},
        mode: 'preview',
        apiBaseUrl: prodApi,
      );

      expect(
        signed,
        'https://api.smartflow.example/api/archivos/preview/tenants/t1/Documento%20Final.pdf?dl_token=ticket_sp',
      );
      expect(signed.contains('%2520'), isFalse);
    });
  });
}
