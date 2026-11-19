import 'package:dio/dio.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:bpm_mobile_client/core/network/app_config.dart';
import 'package:bpm_mobile_client/core/network/network_provider.dart';

class UploadService {
  final Dio _dio;

  UploadService(this._dio);

  Future<MultipartFile> _buildMultipartFile({
    required String fileName,
    Uint8List? bytes,
    String? filePath,
  }) async {
    if (bytes != null) {
      return MultipartFile.fromBytes(bytes, filename: fileName);
    }
    if (!kIsWeb && filePath != null && filePath.isNotEmpty) {
      return MultipartFile.fromFile(filePath, filename: fileName);
    }
    throw ArgumentError('Se requiere bytes o filePath válido para subir $fileName');
  }

  Future<Map<String, dynamic>> uploadCliente({
    required String tramiteId,
    required String fileName,
    Uint8List? bytes,
    String? filePath,
    Function(int sent, int total)? onProgress,
  }) async {
    final formData = FormData.fromMap({
      'file': await _buildMultipartFile(
        fileName: fileName,
        bytes: bytes,
        filePath: filePath,
      ),
      'tramiteId': tramiteId,
    });

    try {
      final response = await _dio.post(
        '/archivos/upload-cliente',
        data: formData,
        onSendProgress: onProgress,
      );
      if (response.statusCode == 200) {
        return response.data as Map<String, dynamic>;
      } else {
        throw Exception(response.data?.toString() ?? 'Error al subir el archivo');
      }
    } on DioException catch (e) {
      final msg = e.response?.data?.toString() ?? e.message ?? 'Error de red';
      throw Exception('Fallo la subida: $msg');
    }
  }

  Future<Map<String, dynamic>> getPrerequisitos(String tramiteId) async {
    try {
      final response = await _dio.get('/tramites/$tramiteId/prerequisitos');
      if (response.statusCode == 200) {
        return response.data as Map<String, dynamic>;
      } else {
        throw Exception('Error al obtener prerrequisitos');
      }
    } on DioException catch (e) {
      throw Exception('Fallo la carga de prerrequisitos: ${e.message}');
    }
  }

  /// Verifica semánticamente un documento o fotografía con Visión IA (IDP) en FastAPI.
  Future<Map<String, dynamic>?> verifyDocumentWithVisionAi({
    required String fileName,
    Uint8List? bytes,
    String? filePath,
    required String requisitoEsperado,
  }) async {
    try {
      final formData = FormData.fromMap({
        'file': await _buildMultipartFile(
          fileName: fileName,
          bytes: bytes,
          filePath: filePath,
        ),
        'requisitos_esperados': requisitoEsperado,
      });
      final aiDio = Dio(BaseOptions(
        connectTimeout: const Duration(seconds: 25),
        receiveTimeout: const Duration(seconds: 45),
      ));
      final resp = await aiDio.post(
        '${AppConfig.aiServiceUrl}/vision/verify-document',
        data: formData,
      );
      if (resp.statusCode == 200 && resp.data is Map<String, dynamic>) {
        return resp.data as Map<String, dynamic>;
      }
    } catch (_) {
      // Degradación elegante si el microservicio IA está offline
    }
    return null;
  }
}

final uploadServiceProvider = Provider<UploadService>((ref) {
  final dio = ref.watch(dioProvider);
  return UploadService(dio);
});
