import 'package:bpm_mobile_client/features/tramites/document_viewer_service.dart';
import 'package:flutter_test/flutter_test.dart';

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
}
