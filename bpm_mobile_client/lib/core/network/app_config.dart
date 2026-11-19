/// Configuración de entorno para la app móvil BPM.
///
/// Activa producción en compilación con `--dart-define=USE_PROD=true`
/// junto con `--dart-define=BPM_API_URL=...`, `BPM_WS_URL=...` y `BPM_AI_URL=...`.
class AppConfig {
  AppConfig._();

  /// ═══ ACTIVAR PRODUCCIÓN EN COMPILACIÓN (--dart-define=USE_PROD=true) ═══
  static const bool useProd =
      bool.fromEnvironment('USE_PROD', defaultValue: false);

  // ── URLs de Producción (inyectadas en build mediante --dart-define) ──
  static const String _prodApiUrl = String.fromEnvironment(
    'BPM_API_URL',
    defaultValue: 'https://api.smartflow.example/api',
  );
  static const String _prodWsUrl = String.fromEnvironment(
    'BPM_WS_URL',
    defaultValue: 'wss://api.smartflow.example/ws-bpm',
  );
  static const String _prodAiUrl = String.fromEnvironment(
    'BPM_AI_URL',
    defaultValue: 'https://ai.smartflow.example/api/ai',
  );

  // ── URLs de Desarrollo Local ──
  static const String _devApiUrlWeb = 'http://localhost:8080/api';
  static const String _devApiUrlMobile = 'http://192.168.100.31:8080/api';
  static const String _devWsUrlWeb = 'ws://localhost:8080/ws-bpm';
  static const String _devWsUrlMobile = 'ws://192.168.100.31:8080/ws-bpm';

  /// URL base de la API REST según el entorno y la plataforma.
  static String get apiUrl {
    if (useProd) return _prodApiUrl;
    // En desarrollo, diferencia entre web y mobile
    return const bool.fromEnvironment('dart.library.html', defaultValue: false)
        ? _devApiUrlWeb
        : _devApiUrlMobile;
  }

  /// URL del WebSocket STOMP según el entorno y la plataforma.
  static String get wsUrl {
    if (useProd) return _prodWsUrl;
    return const bool.fromEnvironment('dart.library.html', defaultValue: false)
        ? _devWsUrlWeb
        : _devWsUrlMobile;
  }

  /// URL del Microservicio de IA (FastAPI) para Visión IA / Voz
  static String get aiServiceUrl {
    if (useProd) return _prodAiUrl;
    return const bool.fromEnvironment('dart.library.html', defaultValue: false)
        ? 'http://localhost:8000/api/ai'
        : 'http://192.168.100.31:8000/api/ai';
  }
}
