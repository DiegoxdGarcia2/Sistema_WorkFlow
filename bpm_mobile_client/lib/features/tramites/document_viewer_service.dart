import 'package:dio/dio.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../../core/network/app_config.dart';
import '../../core/network/network_provider.dart';
import '../../core/theme/smartflow_theme.dart';

String _encodePathSegments(String path) {
  final segments = path.split('/').where((s) => s.isNotEmpty).map((segment) {
    String decoded;
    try {
      decoded = Uri.decodeComponent(segment);
    } catch (_) {
      decoded = segment;
    }
    return Uri.encodeComponent(decoded);
  });
  return segments.join('/');
}

/// Resuelve la URL absoluta de descarga evitando `/api/api/` o doble encoding `%2520`.
String resolveDocumentDownloadUrl(
  Map<String, dynamic> fileInfo, {
  String? apiBaseUrl,
}) {
  var rawBase = (apiBaseUrl ?? AppConfig.apiUrl).trim();
  while (rawBase.endsWith('/')) {
    rawBase = rawBase.substring(0, rawBase.length - 1);
  }
  final origin = rawBase.endsWith('/api')
      ? rawBase.substring(0, rawBase.length - 4)
      : rawBase;

  final rawUrl = (fileInfo['url'] ?? '').toString().trim();
  if (rawUrl.startsWith('http://') || rawUrl.startsWith('https://')) {
    return Uri.encodeFull(rawUrl);
  }
  if (rawUrl.isNotEmpty) {
    final encodedPath = _encodePathSegments(rawUrl);
    return '$origin/$encodedPath';
  }

  final rawId = (fileInfo['id'] ?? '').toString().trim();
  if (rawId.isNotEmpty) {
    final encodedId = _encodePathSegments(rawId);
    return '$origin/api/archivos/download/$encodedId';
  }

  throw ArgumentError('El archivo no cuenta con URL ni identificador de descarga.');
}

/// Extrae la clave S3/GridFS (`target`) para solicitar un ticket temporal firmado (`dl_token`).
String? extractDocumentTargetKey(Map<String, dynamic> fileInfo) {
  final rawUrl = (fileInfo['url'] ?? '').toString().trim();
  for (final marker in const ['/archivos/download/', '/archivos/preview/']) {
    final idx = rawUrl.indexOf(marker);
    if (idx >= 0) {
      final rawTail = rawUrl.substring(idx + marker.length).split('?').first;
      if (rawTail.isNotEmpty) {
        try {
          return rawTail
              .split('/')
              .where((s) => s.isNotEmpty)
              .map(Uri.decodeComponent)
              .join('/');
        } catch (_) {
          return rawTail;
        }
      }
    }
  }
  final rawId = (fileInfo['id'] ?? '').toString().trim();
  return rawId.isNotEmpty ? rawId : null;
}

/// Adjunta o reemplaza el parámetro `dl_token` preservando el resto de la URL.
String appendDownloadToken(String url, String token) {
  final uri = Uri.parse(url);
  final mergedParams = Map<String, String>.from(uri.queryParameters);
  mergedParams['dl_token'] = token;
  return uri.replace(queryParameters: mergedParams).toString();
}

/// Determina el tipo MIME adecuado para lanzar el visor nativo de Android.
String resolveMimeType(String fileName) {
  final lower = fileName.trim().toLowerCase();
  if (lower.endsWith('.pdf')) return 'application/pdf';
  if (lower.endsWith('.jpg') || lower.endsWith('.jpeg')) return 'image/jpeg';
  if (lower.endsWith('.png')) return 'image/png';
  if (lower.endsWith('.webp')) return 'image/webp';
  if (lower.endsWith('.gif')) return 'image/gif';
  if (lower.endsWith('.docx')) {
    return 'application/vnd.openxmlformats-officedocument.wordprocessingml.document';
  }
  if (lower.endsWith('.doc')) return 'application/msword';
  if (lower.endsWith('.xlsx')) {
    return 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
  }
  if (lower.endsWith('.xls')) return 'application/vnd.ms-excel';
  if (lower.endsWith('.txt')) return 'text/plain';
  return 'application/octet-stream';
}

/// Indica si el nombre corresponde a una imagen previsualizable con `Image.memory`.
bool isImageFileName(String fileName) {
  final lower = fileName.trim().toLowerCase();
  return lower.endsWith('.jpg') ||
      lower.endsWith('.jpeg') ||
      lower.endsWith('.png') ||
      lower.endsWith('.webp') ||
      lower.endsWith('.gif');
}

class DocumentViewerService {
  static const MethodChannel _channel =
      MethodChannel('com.smartflow.bpm/document_viewer');

  final Dio _authenticatedDio;

  DocumentViewerService(this._authenticatedDio);

  String? _resolvePreviewPath(Map<String, dynamic> fileInfo) {
    final rawUrl = (fileInfo['url'] ?? '').toString().trim();
    const marker = '/archivos/download/';
    if (rawUrl.contains(marker)) {
      final tail = rawUrl.substring(rawUrl.indexOf(marker) + marker.length);
      if (tail.isNotEmpty) {
        return '/archivos/preview/${_encodePathSegments(tail)}';
      }
    }
    final rawId = (fileInfo['id'] ?? '').toString().trim();
    if (rawId.isNotEmpty) {
      return '/archivos/preview/${_encodePathSegments(rawId)}';
    }
    return null;
  }

  /// Obtiene una URL absoluta firmada con `dl_token` temporal desde `/api/archivos/download-ticket`.
  Future<String> resolveSignedDownloadUrl(
    Map<String, dynamic> fileInfo, {
    String mode = 'preview',
    String? apiBaseUrl,
  }) async {
    final fallbackUrl = resolveDocumentDownloadUrl(fileInfo, apiBaseUrl: apiBaseUrl);
    final target = extractDocumentTargetKey(fileInfo);
    if (target == null || target.isEmpty) {
      return fallbackUrl;
    }

    var rawBase = (apiBaseUrl ?? AppConfig.apiUrl).trim();
    while (rawBase.endsWith('/')) {
      rawBase = rawBase.substring(0, rawBase.length - 1);
    }
    final origin = rawBase.endsWith('/api')
        ? rawBase.substring(0, rawBase.length - 4)
        : rawBase;

    try {
      final resp = await _authenticatedDio.get<dynamic>(
        '/archivos/download-ticket',
        queryParameters: {'target': target, 'mode': mode},
      );
      if (resp.data is Map) {
        final data = Map<String, dynamic>.from(resp.data as Map);
        final signedPathOrUrl =
            (data['url'] ?? '').toString().trim().replaceAll(' ', '%20');
        if (signedPathOrUrl.isNotEmpty) {
          if (signedPathOrUrl.startsWith('http://') ||
              signedPathOrUrl.startsWith('https://')) {
            return signedPathOrUrl;
          }
          final cleanPath = signedPathOrUrl.startsWith('/')
              ? signedPathOrUrl
              : '/$signedPathOrUrl';
          return '$origin$cleanPath';
        }
        final token = (data['dlToken'] ?? data['token'] ?? '').toString().trim();
        if (token.isNotEmpty) {
          return appendDownloadToken(fallbackUrl, token);
        }
      }
    } catch (e) {
      debugPrint('[DocumentViewerService] Fallback URL sin download-ticket: $e');
    }
    return fallbackUrl;
  }

  /// Descarga los bytes del archivo usando ticket temporal firmado (`dl_token`)
  /// y utiliza `/archivos/preview/...` autenticado como respaldo si hiciera falta.
  Future<Uint8List> downloadBytes({
    required Map<String, dynamic> fileInfo,
    void Function(double progress)? onProgress,
  }) async {
    final downloadUrl = await resolveSignedDownloadUrl(fileInfo, mode: 'download');
    final cleanDio = Dio(
      BaseOptions(
        connectTimeout: const Duration(seconds: 25),
        receiveTimeout: const Duration(seconds: 60),
        followRedirects: true,
        maxRedirects: 5,
      ),
    );

    try {
      final resp = await cleanDio.get<List<int>>(
        downloadUrl,
        options: Options(responseType: ResponseType.bytes),
        onReceiveProgress: (received, total) {
          if (total > 0 && onProgress != null) {
            onProgress((received / total).clamp(0.0, 1.0));
          }
        },
      );
      final bytes = resp.data;
      if (bytes != null && bytes.isNotEmpty) {
        return Uint8List.fromList(bytes);
      }
    } catch (primaryError) {
      final previewPath = _resolvePreviewPath(fileInfo);
      if (previewPath == null) rethrow;

      try {
        final fallbackResp = await _authenticatedDio.get<List<int>>(
          previewPath,
          options: Options(responseType: ResponseType.bytes),
          onReceiveProgress: (received, total) {
            if (total > 0 && onProgress != null) {
              onProgress((received / total).clamp(0.0, 1.0));
            }
          },
        );
        final bytes = fallbackResp.data;
        if (bytes != null && bytes.isNotEmpty) {
          return Uint8List.fromList(bytes);
        }
      } catch (_) {
        throw Exception('No se pudo descargar el documento: $primaryError');
      }
    }

    throw Exception('El documento descargado está vacío.');
  }

  Future<bool> openFileOnAndroid({
    required Uint8List bytes,
    required String fileName,
    required String mimeType,
    String? fallbackUrl,
  }) async {
    if (kIsWeb) return false;
    try {
      final opened = await _channel.invokeMethod<bool>('openFileBytes', {
        'bytes': bytes,
        'fileName': fileName,
        'mimeType': mimeType,
        'fallbackUrl': fallbackUrl,
      });
      return opened == true;
    } catch (e) {
      debugPrint('[DocumentViewerService] Error abriendo archivo en Android: $e');
      return false;
    }
  }

  Future<bool> openUrlOnAndroid(String url) async {
    if (kIsWeb) return false;
    try {
      final opened = await _channel.invokeMethod<bool>('openUrl', {
        'url': url,
      });
      return opened == true;
    } catch (e) {
      debugPrint('[DocumentViewerService] Error abriendo URL externa: $e');
      return false;
    }
  }
}

final documentViewerServiceProvider = Provider<DocumentViewerService>((ref) {
  final dio = ref.watch(dioProvider);
  return DocumentViewerService(dio);
});

/// Visor modal con zoom interactivo para imágenes descargadas de AWS S3.
Future<void> showImagePreviewModal(
  BuildContext context, {
  required Uint8List bytes,
  required String fileName,
  Future<void> Function()? onOpenExternal,
}) {
  return Navigator.of(context).push(
    MaterialPageRoute<void>(
      fullscreenDialog: true,
      builder: (_) => _ImagePreviewPage(
        bytes: bytes,
        fileName: fileName,
        onOpenExternal: onOpenExternal,
      ),
    ),
  );
}

class _ImagePreviewPage extends StatefulWidget {
  final Uint8List bytes;
  final String fileName;
  final Future<void> Function()? onOpenExternal;

  const _ImagePreviewPage({
    required this.bytes,
    required this.fileName,
    this.onOpenExternal,
  });

  @override
  State<_ImagePreviewPage> createState() => _ImagePreviewPageState();
}

class _ImagePreviewPageState extends State<_ImagePreviewPage> {
  bool _openingExternal = false;

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: Colors.black,
      appBar: AppBar(
        backgroundColor: SmartFlowColors.navy,
        foregroundColor: Colors.white,
        title: Text(
          widget.fileName,
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: const TextStyle(fontSize: 15.5, fontWeight: FontWeight.w700),
        ),
        actions: [
          if (!kIsWeb && widget.onOpenExternal != null)
            IconButton(
              icon: _openingExternal
                  ? const SizedBox(
                      width: 18,
                      height: 18,
                      child: CircularProgressIndicator(
                        strokeWidth: 2,
                        color: Colors.white,
                      ),
                    )
                  : const Icon(Icons.open_in_new_rounded),
              tooltip: 'Abrir en otra app',
              onPressed: _openingExternal
                  ? null
                  : () async {
                      setState(() => _openingExternal = true);
                      try {
                        await widget.onOpenExternal!();
                      } finally {
                        if (mounted) {
                          setState(() => _openingExternal = false);
                        }
                      }
                    },
            ),
        ],
      ),
      body: SafeArea(
        child: Center(
          child: InteractiveViewer(
            minScale: 0.7,
            maxScale: 4.5,
            child: Image.memory(
              widget.bytes,
              fit: BoxFit.contain,
              errorBuilder: (_, __, ___) => const Padding(
                padding: EdgeInsets.all(24),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Icon(Icons.broken_image_outlined, color: Colors.white54, size: 52),
                    SizedBox(height: 12),
                    Text(
                      'No se pudo renderizar esta imagen.',
                      style: TextStyle(color: Colors.white70),
                      textAlign: TextAlign.center,
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
