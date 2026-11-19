import 'dart:convert';
import 'package:dio/dio.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:hive_flutter/hive_flutter.dart';
import 'app_config.dart';

/// Perfil real del usuario autenticado almacenado localmente en Hive.
class UserProfile {
  final String id;
  final String nombre;
  final String apellido;
  final String email;
  final String rol;
  final String tenantId;
  final String tenantNombre;
  final String? clienteId;

  const UserProfile({
    required this.id,
    required this.nombre,
    required this.apellido,
    required this.email,
    required this.rol,
    required this.tenantId,
    required this.tenantNombre,
    this.clienteId,
  });

  String get fullName {
    final combined = '$nombre $apellido'.trim();
    return combined.isEmpty ? email : combined;
  }

  String get initials {
    final parts = fullName.split(RegExp(r'\s+')).where((p) => p.isNotEmpty).toList();
    if (parts.length >= 2) {
      return '${parts.first[0]}${parts[1][0]}'.toUpperCase();
    }
    if (parts.isNotEmpty && parts.first.length >= 2) {
      return parts.first.substring(0, 2).toUpperCase();
    }
    return parts.isNotEmpty ? parts.first[0].toUpperCase() : 'SF';
  }

  factory UserProfile.fromJson(Map<String, dynamic> json) {
    return UserProfile(
      id: (json['id'] ?? '').toString(),
      nombre: (json['nombre'] ?? '').toString(),
      apellido: (json['apellido'] ?? '').toString(),
      email: (json['email'] ?? '').toString(),
      rol: (json['rol'] ?? 'CLIENTE').toString(),
      tenantId: (json['tenantId'] ?? '').toString(),
      tenantNombre: (json['tenantNombre'] ?? 'SmartFlow BPM').toString(),
      clienteId: json['clienteId']?.toString(),
    );
  }

  Map<String, dynamic> toJson() {
    return {
      'id': id,
      'nombre': nombre,
      'apellido': apellido,
      'email': email,
      'rol': rol,
      'tenantId': tenantId,
      'tenantNombre': tenantNombre,
      'clienteId': clienteId,
    };
  }
}

Map<String, dynamic>? decodeJwtClaims(String? token) {
  if (token == null || token.isEmpty) return null;
  try {
    final parts = token.split('.');
    if (parts.length != 3) return null;
    final normalized = base64Url.normalize(parts[1]);
    final decoded = utf8.decode(base64Url.decode(normalized));
    final map = json.decode(decoded);
    return map is Map<String, dynamic> ? map : null;
  } catch (e) {
    debugPrint('[JWT] Error decodificando claims: $e');
    return null;
  }
}

class AuthTokenNotifier extends Notifier<String?> {
  @override
  String? build() {
    try {
      final box = Hive.box('auth_box');
      return box.get('token') as String?;
    } catch (e, s) {
      debugPrint('[AuthTokenNotifier] Error loading token: $e\n$s');
      return null;
    }
  }

  void setToken(String? token) {
    state = token;
    try {
      final box = Hive.box('auth_box');
      if (token == null) {
        box.delete('token');
      } else {
        box.put('token', token);
      }
    } catch (e, s) {
      debugPrint('[AuthTokenNotifier] Error saving token: $e\n$s');
    }
  }
}

final authTokenProvider = NotifierProvider<AuthTokenNotifier, String?>(() => AuthTokenNotifier());

class ClientIdNotifier extends Notifier<String?> {
  @override
  String? build() {
    try {
      final box = Hive.box('auth_box');
      final clienteId = box.get('clienteId') as String?;
      if (clienteId != null && clienteId.isNotEmpty) {
        return clienteId;
      }
      final claims = decodeJwtClaims(box.get('token') as String?);
      final extractedId = claims?['clienteId']?.toString();
      if (extractedId != null && extractedId.isNotEmpty) {
        box.put('clienteId', extractedId);
        return extractedId;
      }
    } catch (e, s) {
      debugPrint('[ClientIdNotifier] Error building: $e\n$s');
    }
    return null;
  }

  void setClientId(String? clientId) {
    state = clientId;
    try {
      final box = Hive.box('auth_box');
      if (clientId == null) {
        box.delete('clienteId');
      } else {
        box.put('clienteId', clientId);
      }
    } catch (e, s) {
      debugPrint('[ClientIdNotifier] Error saving clientId: $e\n$s');
    }
  }
}

final clientIdProvider = NotifierProvider<ClientIdNotifier, String?>(() => ClientIdNotifier());

class UserProfileNotifier extends Notifier<UserProfile?> {
  @override
  UserProfile? build() {
    try {
      final box = Hive.box('auth_box');
      final raw = box.get('user_profile');
      if (raw is String && raw.isNotEmpty) {
        final decoded = json.decode(raw);
        if (decoded is Map<String, dynamic>) {
          return UserProfile.fromJson(decoded);
        }
      } else if (raw is Map) {
        return UserProfile.fromJson(Map<String, dynamic>.from(raw));
      }

      // Fallback para sesiones previas basadas solo en JWT
      final claims = decodeJwtClaims(box.get('token') as String?);
      if (claims != null) {
        return UserProfile(
          id: (claims['id'] ?? '').toString(),
          nombre: '',
          apellido: '',
          email: (claims['sub'] ?? '').toString(),
          rol: (claims['rol'] ?? 'CLIENTE').toString(),
          tenantId: (claims['tenantId'] ?? '').toString(),
          tenantNombre: 'SmartFlow BPM',
          clienteId: claims['clienteId']?.toString(),
        );
      }
    } catch (e, s) {
      debugPrint('[UserProfileNotifier] Error cargando perfil: $e\n$s');
    }
    return null;
  }

  void setProfile(UserProfile? profile) {
    state = profile;
    try {
      final box = Hive.box('auth_box');
      if (profile == null) {
        box.delete('user_profile');
      } else {
        box.put('user_profile', json.encode(profile.toJson()));
      }
    } catch (e, s) {
      debugPrint('[UserProfileNotifier] Error guardando perfil: $e\n$s');
    }
  }
}

final userProfileProvider =
    NotifierProvider<UserProfileNotifier, UserProfile?>(() => UserProfileNotifier());

final dioProvider = Provider<Dio>((ref) {
  final dio = Dio(
    BaseOptions(
      baseUrl: AppConfig.apiUrl,
      connectTimeout: const Duration(seconds: 30),
      receiveTimeout: const Duration(seconds: 30),
      headers: {
        'Content-Type': 'application/json',
        'Accept': 'application/json',
      },
    ),
  );

  dio.interceptors.add(InterceptorsWrapper(
    onRequest: (options, handler) {
      final token = ref.read(authTokenProvider);
      if (token != null) {
        options.headers['Authorization'] = 'Bearer $token';
      }
      return handler.next(options);
    },
    onError: (DioException e, handler) {
      if (e.response?.statusCode == 401) {
        debugPrint('[HTTP] Sesión no autorizada (401) en ${e.requestOptions.path}');
      }
      return handler.next(e);
    },
  ));

  return dio;
});
