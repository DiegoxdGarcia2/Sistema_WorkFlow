import { Component, OnInit, OnDestroy, ChangeDetectorRef } from '@angular/core';
import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { AuthService } from '../../services/auth.service';
import { SubscriptionService } from '../../services/subscription.service';
import { environment } from '../../../environments/environment';

export type LangCode = 'ES' | 'EN' | 'PT';
export type HeroTab = 'bpmn' | 'crdt' | 'onnx' | 'mobile';
export type GalleryTab = 'designer' | 'analytics' | 'billing' | 'hero_art' | 'team_art' | 'mobile_art';
export type LegalTab = 'terms' | 'privacy' | 'ley164';

interface PlanCard {
  codigo: 'STARTER' | 'PRO' | 'ENTERPRISE';
  nombre: string;
  subtitulo: string;
  badge?: string;
  precioMensualUsd: number;
  precioAnualUsd: number;
  precioMensualBob: number;
  precioAnualBob: number;
  usuariosLabel: string;
  flujosLabel: string;
  tramitesLabel: string;
  storageLabel: string;
  slaSupport: string;
  features: string[];
  highlighted: boolean;
}

interface ChatMessage {
  sender: 'bot' | 'user';
  text: string;
  time: string;
  actionType?: 'ticket' | 'oneclick' | 'pricing' | 'offline_guide' | null;
}

interface FaqItem {
  id: string;
  category: string;
  question: string;
  answer: string;
}

@Component({
  selector: 'app-landing',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink],
  templateUrl: './landing.component.html',
  styleUrl: './landing.component.css',
})
export class LandingComponent implements OnInit, OnDestroy {
  // Language & Theme (7.4 Estrategia Progresiva: i18n + Theme)
  currentLang: LangCode = 'ES';
  isDark = true;
  mobileMenuOpen = false;

  // Smart Top Auto-Reveal Navbar + Scroll-Spy Quick Navigation
  isScrolledDown = false;
  navRevealedByHover = false;
  navPinned = false;
  scrollProgress = 0;
  activeSectionId = 'inicio';
  private lastScrollY = 0;
  private isPointerInHeader = false;

  readonly navSections = [
    { id: 'inicio', label: 'Inicio', icon: 'home' },
    { id: 'video-demo', label: 'Video Demo', icon: 'smart_display' },
    { id: 'galeria', label: 'Galería', icon: 'collections' },
    { id: 'caracteristicas', label: 'Características', icon: 'auto_awesome' },
    { id: 'precios', label: 'Precios', icon: 'payments' },
    { id: 'quienes-somos', label: 'Quiénes Somos', icon: 'groups' },
    { id: 'soporte', label: 'Soporte', icon: 'support_agent' },
    { id: 'mejoras', label: 'PWA & i18n', icon: 'sync' },
    { id: 'contacto', label: 'Contáctanos', icon: 'mail' },
    { id: 'legal', label: 'Legal & Privacidad', icon: 'gavel' },
  ];

  // Network & PWA Status (7.4 Estrategia Progresiva: PWA Offline-First)
  isOnline = typeof navigator !== 'undefined' ? navigator.onLine : true;
  simulatedOffline = false;
  pwaPendingQueue = 2;
  pwaLastSync = 'Sincronizado hace 12 s';

  // Hero Interactive Stage Tabs
  activeHeroTab: HeroTab = 'bpmn';
  private heroCycleTimer: any = null;
  heroAutoCycle = true;

  // Interactive Video Walkthrough Player (#video-demo)
  videoPlaying = false;
  videoProgress = 18;
  activeVideoScene = 0; // 0..3
  videoSpeed: 1 | 1.5 = 1;
  private videoTimer: any = null;

  readonly videoScenes = [
    {
      index: 0,
      timeRange: '00:00 - 00:15',
      badge: 'ESCENA 01 · CARRIL IA (FASTAPI)',
      title: 'Modelación y Radicación Asistida por Voz con OpenAI Whisper + Llama 3 (Groq LPU)',
      narration:
        'El solicitante o analista dicta su requerimiento o importa un PDF normativo. OpenAI Whisper normaliza el audio y Groq LPU extrae entidades NER y topología BPMN en menos de 450 ms.',
      metricLabel: 'Latencia Inferencia Groq LPU',
      metricValue: '380 ms (< 450 ms)',
      stack: ['OpenAI Whisper ASR', 'Llama 3 70B', 'LangChain + Pydantic', 'FastAPI ASGI'],
    },
    {
      index: 1,
      timeRange: '00:15 - 00:30',
      badge: 'ESCENA 02 · NÚCLEO SPRING BOOT',
      title: 'Orquestación Multi-Tenant Segura y Enrutamiento Predictivo de Tareas',
      narration:
        'El Backend Core (Spring Boot 3.4) asigna un identificador inmutable tenant_id, valida RBAC con JWT y distribuye la tarea al funcionario óptimo mediante carga histórica.',
      metricLabel: 'Aislamiento Multi-Inquilino',
      metricValue: 'PostgreSQL RLS + JWT',
      stack: ['Spring Boot 3.4', 'Java 17/21', 'PostgreSQL RLS', 'Auditoria AOP SHA-256'],
    },
    {
      index: 2,
      timeRange: '00:30 - 00:45',
      badge: 'ESCENA 03 · TIEMPO REAL (CRDT)',
      title: 'Edición Colaborativa Simultánea sin Conflictos vía WebSockets STOMP + Yjs + Redis',
      narration:
        'Múltiples revisores redactan resoluciones e informes técnicos al mismo tiempo sobre el mismo expediente. Los deltas binarios CRDT convergen de forma matemática sin sobrescrituras.',
      metricLabel: 'Convergencia CRDT WAN/LAN',
      metricValue: '84 ms (0 colisiones)',
      stack: ['WebSockets RFC 6455', 'Protocolo STOMP', 'Yjs CRDT Binario', 'Redis Pub/Sub'],
    },
    {
      index: 3,
      timeRange: '00:45 - 01:00',
      badge: 'ESCENA 04 · CAMPO & ONNX',
      title: 'Inspección Móvil Flutter Offline-First y Detección de Anomalías con ONNX Runtime',
      narration:
        'Inspectores operan en zonas rurales sin señal guardando actas y firmas en SQLite/Hive. Al recuperar red, Sync Worker consolida el lote mientras los Autoencoders ONNX alertan desvíos de SLA.',
      metricLabel: 'Reducción de Cuellos de Botella',
      metricValue: '-65% Tiempo de Ciclo',
      stack: ['Flutter AOT', 'SQLite + Sync Worker', 'TensorFlow Autoencoder', 'ONNX Runtime'],
    },
  ];

  // Visual Showcase Gallery (7.5 Imagenes reales + renders editoriales)
  activeGalleryTab: GalleryTab = 'designer';
  readonly galleryItems: {
    id: GalleryTab;
    label: string;
    tag: string;
    title: string;
    caption: string;
    imageUrl: string;
    fallbackIcon: string;
  }[] = [
    {
      id: 'designer',
      label: 'Diseñador BPMN + IA',
      tag: 'MÓDULO WEB PRINCIPAL',
      title: 'Lienzo Visual BPMN 2.5+ con Importador PDF e IA Generativa',
      caption: 'Creación y edición de carriles (swimlanes), compuertas condicionales, SLA por tarea y generación automática desde documentos normativos o dictado por voz.',
      imageUrl: 'assets/landing/screen_designer.png',
      fallbackIcon: 'account_tree',
    },
    {
      id: 'analytics',
      label: 'Process Mining & IA',
      tag: 'GEMELO DIGITAL & ONNX',
      title: 'Dashboard Analítico, Mapa de Calor y Simulador What-If',
      caption: 'Detección temprana de anomalías mediante Autoencoders en ONNX Runtime, proyección de tiempos de resolución y distribución de carga departamental.',
      imageUrl: 'assets/landing/screen_analytics.png',
      fallbackIcon: 'monitoring',
    },
    {
      id: 'billing',
      label: 'Suscripciones Stripe SaaS',
      tag: 'FACTURACIÓN MULTI-MONEDA',
      title: 'Pasarela SaaS Multi-Tenant con Stripe Checkout (USD / BOB)',
      caption: 'Gestión de planes corporativos Starter, Pro Business y Enterprise con soporte nativo para Dólares Estadounidenses (USD) y Bolivianos (Bs.).',
      imageUrl: 'assets/landing/screen_billing.png',
      fallbackIcon: 'credit_card',
    },
    {
      id: 'hero_art',
      label: 'Arquitectura Neuronal BPM',
      tag: 'ECOSISTEMA COGNITIVO',
      title: 'Red de Nodos Inteligentes y Orquestación en la Nube',
      caption: 'Representación visual del núcleo SmartFlow Technologies S.R.L. uniendo flujos empresariales con inferencia en Groq LPU.',
      imageUrl: 'assets/landing/smartflow_hero_visual.png',
      fallbackIcon: 'hub',
    },
    {
      id: 'team_art',
      label: 'Colaboración CRDT en Vivo',
      tag: 'EQUIPOS EN SANTA CRUZ',
      title: 'Edición Simultánea de Expedientes en Tiempo Real',
      caption: 'Entorno colaborativo donde analistas, abogados y técnicos redactan dictámenes concurrentemente mediante WebSockets y Yjs.',
      imageUrl: 'assets/landing/smartflow_about_team.png',
      fallbackIcon: 'groups',
    },
    {
      id: 'mobile_art',
      label: 'App Móvil Offline-First',
      tag: 'FLUTTER + SYNC WORKER',
      title: 'Continuidad Operativa Total en Trabajo de Campo',
      caption: 'Inspectores técnicos capturan evidencias fotográficas y firmas manuscritas sin cobertura de red con sincronización determinista al reconectar.',
      imageUrl: 'assets/landing/smartflow_mobile_offline.png',
      fallbackIcon: 'smartphone',
    },
  ];

  // Pricing & Stripe Subscription State
  billingCycle: 'MONTH' | 'YEAR' = 'MONTH';
  currency: 'USD' | 'BOB' = 'USD';
  roiUsers = 35;
  roiMonthlyProcedures = 1200;

  readonly plans: PlanCard[] = [
    {
      codigo: 'STARTER',
      nombre: 'Plan Básico (Trial 14 Días)',
      subtitulo: 'Ideal para pequeñas empresas y equipos piloto que inician su transformación digital.',
      precioMensualUsd: 0,
      precioAnualUsd: 0,
      precioMensualBob: 0,
      precioAnualBob: 0,
      usuariosLabel: 'Hasta 10 usuarios activos',
      flujosLabel: '3 flujos BPMN activos',
      tramitesLabel: '150 trámites / mes',
      storageLabel: '1 GB almacenamiento S3',
      slaSupport: 'Soporte Nivel 1 (Chatbot IA + FAQ)',
      features: [
        'Diseñador visual BPMN 2.5+ completo',
        'Aislamiento seguro Multi-Tenant (RLS)',
        'Seguimiento público por código QR SHA-256',
        '14 días de prueba sin tarjeta de crédito',
      ],
      highlighted: false,
    },
    {
      codigo: 'PRO',
      nombre: 'Plan Pro Business',
      subtitulo: 'Potencia operativa con Inteligencia Artificial Groq LPU, edición CRDT y cliente móvil offline.',
      badge: 'MÁS POPULAR · RECOMENDADO',
      precioMensualUsd: 49,
      precioAnualUsd: 39,
      precioMensualBob: 340,
      precioAnualBob: 272,
      usuariosLabel: 'Hasta 50 usuarios corporativos',
      flujosLabel: '25 flujos BPMN publicados',
      tramitesLabel: '2,500 trámites / mes',
      storageLabel: '25 GB en AWS S3 cifrado AES-256',
      slaSupport: 'Soporte Nivel 2 Prioritario (SLA <= 8 h)',
      features: [
        'Modelado e Importación PDF asistida por Voz/Texto (Whisper + Llama 3)',
        'Sala de Edición Colaborativa en Tiempo Real (Yjs CRDT + Redis)',
        'App Móvil Flutter Offline-First con Sync Worker automático',
        'Tableros Analíticos ECharts y detección temprana de retrasos',
      ],
      highlighted: true,
    },
    {
      codigo: 'ENTERPRISE',
      nombre: 'Plan Enterprise Corporate',
      subtitulo: 'Escalabilidad ilimitada para cooperativas, banca, industria y entidades gubernamentales.',
      badge: 'SLA 99.9% · ONNX DEDICADO',
      precioMensualUsd: 149,
      precioAnualUsd: 119,
      precioMensualBob: 1030,
      precioAnualBob: 824,
      usuariosLabel: 'Usuarios y roles ilimitados',
      flujosLabel: 'Flujos BPMN y reglas ilimitadas',
      tramitesLabel: 'Trámites mensuales ilimitados',
      storageLabel: '100+ GB S3 con respaldo 30 días',
      slaSupport: 'Soporte Nivel 3 Ingeniería + Remoto One-Click 24/7',
      features: [
        'Todo lo incluido en Pro Business sin límites operativos',
        'Redes Neuronales Autoencoder (ONNX Runtime) y Gemelo Digital What-If',
        'Auditoría inmutable MongoDB con firma criptográfica SHA-256',
        'Facturación corporativa USD/BOB vía Stripe e integración SSO / Webhooks',
      ],
      highlighted: false,
    },
  ];

  // Express Stripe Subscription Modal (when unauthenticated user picks PRO or ENTERPRISE)
  showSubscribeModal = false;
  selectedPlanForCheckout: PlanCard | null = null;
  subEmpresa = '';
  subAdminName = '';
  subEmail = '';
  subPassword = '';
  subLoading = false;
  subError = '';
  subSuccessMsg = '';

  // Support Escalation State (7.2 & 7.3)
  activeSupportTier: 1 | 2 | 3 = 1;
  remoteSessionCode = '';
  remoteSessionCopied = false;
  faqSearch = '';
  openFaqId: string | null = 'faq-1';

  readonly faqs: FaqItem[] = [
    {
      id: 'faq-1',
      category: 'Arquitectura Multi-Tenant',
      question: '¿Cómo garantiza SmartFlow que los datos de mi empresa estén aislados de otros clientes?',
      answer:
        'Implementamos aislamiento lógico obligatorio mediante tenant_id en cada consulta y políticas de Row-Level Security (RLS) en PostgreSQL, además de validación criptográfica mediante JSON Web Tokens (JWT) y cifrado en reposo AES-256 para archivos en AWS S3.',
    },
    {
      id: 'faq-2',
      category: 'App Móvil Offline-First',
      question: '¿Qué sucede si mis inspectores en campo pierden conexión a Internet?',
      answer:
        'La aplicación móvil en Flutter almacena formularios, fotografías probatorias y firmas manuscritas en una base de datos local embebida (SQLite + Hive) en estado PENDING_SYNC. Al restablecerse la red, el servicio Sync Worker envía el lote con tokens de idempotencia y resolución Last-Write-Wins.',
    },
    {
      id: 'faq-3',
      category: 'Suscripción Stripe & Pagos',
      question: '¿Puedo pagar mi suscripción en Bolivianos (Bs.) además de Dólares (USD)?',
      answer:
        'Sí. Nuestra pasarela integrada con Stripe Checkout permite alternar entre moneda internacional USD ($) y moneda nacional BOB (Bs.), tanto en ciclos mensuales como anuales con un 20% de descuento automático.',
    },
    {
      id: 'faq-4',
      category: 'IA Generativa & PDF',
      question: '¿Cómo funciona el importador de manuales normativos PDF o dictado por voz?',
      answer:
        'OpenAI Whisper transcribe las instrucciones habladas en español local, mientras Llama 3 acelerado en unidades Groq LPU (< 450 ms) valida si el texto o PDF describe un proceso organizacional real y genera automáticamente nodos, carriles y compuertas BPMN 2.5+.',
    },
    {
      id: 'faq-5',
      category: 'Soporte Técnico SLA',
      question: '¿Cómo escala un incidente si el Chatbot de Nivel 1 no resuelve mi problema?',
      answer:
        'Nuestro flujo de derivación progresiva transfiere el contexto y los logs adjuntos al Agente Help-Desk de Nivel 2 (SLA <= 8 h) y, en casos críticos de infraestructura o error 504, habilita una sesión remota cifrada "One-Click" con un Ingeniero de Plataforma de Nivel 3.',
    },
  ];

  // Interactive Support Chatbot Widget (7.3 Auto-soporte progresivo)
  chatbotOpen = false;
  chatInput = '';
  chatMessages: ChatMessage[] = [
    {
      sender: 'bot',
      text: 'Bienvenido al Asistente de Soporte Progresivo de SmartFlow Technologies S.R.L. Puedo diagnosticar fallos como "no sincroniza", "error 504", orientarte sobre precios Stripe o derivarte a Soporte Nivel 2.',
      time: 'Ahora',
      actionType: null,
    },
  ];

  // Contact Form State (#contacto)
  contactName = '';
  contactCompany = '';
  contactEmail = '';
  contactPhone = '';
  contactPlan = 'Plan Pro Business (Prueba / Demo)';
  contactMessage = '';
  contactSending = false;
  contactSubmittedTicket = '';
  contactEmailSent = false;
  contactLastSubmitted: { name: string; company: string; email: string; plan: string; message: string } | null = null;
  contactError = '';

  // Modals: Legal (Terms/Privacy/Ley 164) & APK Download & Video Fullscreen Modal
  showLegalModal = false;
  activeLegalTab: LegalTab = 'terms';
  showApkModal = false;
  showVideoModal = false;

  // Dynamic Lightbox for 7.5 images
  lightboxItem: { title: string; imageUrl: string; caption: string } | null = null;

  // Translations Dictionary (7.4 Internacionalización ES/EN/PT)
  readonly i18n: Record<
    LangCode,
    {
      navHome: string;
      navFeatures: string;
      navVideo: string;
      navPricing: string;
      navAbout: string;
      navSupport: string;
      navContact: string;
      btnApk: string;
      btnLogin: string;
      btnPanel: string;
      btnTrial: string;
      heroBadge: string;
      heroTitlePrefix: string;
      heroTitleHighlight: string;
      heroSubtitle: string;
      heroCtaPrimary: string;
      heroCtaVideo: string;
      heroCtaPricing: string;
      slogan: string;
    }
  > = {
    ES: {
      navHome: 'Inicio',
      navFeatures: 'Características',
      navVideo: 'Video Demo',
      navPricing: 'Precios',
      navAbout: 'Quiénes Somos',
      navSupport: 'Soporte',
      navContact: 'Contáctanos',
      btnApk: 'Descargar APK',
      btnLogin: 'Iniciar Sesión',
      btnPanel: 'Ir a mi Panel',
      btnTrial: 'Prueba Gratis',
      heroBadge: 'GROQ LPU IA (< 450 MS) · YJS CRDT · FLUTTER OFFLINE-FIRST · STRIPE USD/BOB',
      heroTitlePrefix: 'Transforma Flujos Rígidos en ',
      heroTitleHighlight: 'Ecosistemas BPM Inteligentes en Tiempo Real',
      heroSubtitle:
        'Plataforma SaaS Multi-tenant desarrollada por SmartFlow Technologies S.R.L. Modela flujos por voz y PDF con Llama 3, edita resoluciones sin conflictos vía WebSockets + Redis, predice cuellos de botella con Autoencoders ONNX y opera en campo sin Internet.',
      heroCtaPrimary: 'Comenzar Prueba Gratuita (14 Días)',
      heroCtaVideo: 'Ver Video Demo Interactivo',
      heroCtaPricing: 'Planes y Suscripción Stripe',
      slogan: 'Inteligencia y agilidad en cada proceso',
    },
    EN: {
      navHome: 'Home',
      navFeatures: 'Features',
      navVideo: 'Video Demo',
      navPricing: 'Pricing',
      navAbout: 'About Us',
      navSupport: 'Support',
      navContact: 'Contact',
      btnApk: 'Download APK',
      btnLogin: 'Sign In',
      btnPanel: 'Open Console',
      btnTrial: 'Free Trial',
      heroBadge: 'GROQ LPU AI (< 450 MS) · YJS CRDT · FLUTTER OFFLINE-FIRST · STRIPE USD/BOB',
      heroTitlePrefix: 'Transform Rigid Workflows into ',
      heroTitleHighlight: 'Intelligent Real-Time BPM Ecosystems',
      heroSubtitle:
        'Multi-tenant SaaS BPM platform engineered by SmartFlow Technologies S.R.L. Model workflows via voice & PDF with Llama 3, co-edit documents conflict-free with WebSockets + Redis, predict bottlenecks via ONNX Autoencoders, and sync field work offline.',
      heroCtaPrimary: 'Start 14-Day Free Trial',
      heroCtaVideo: 'Watch Interactive Video Demo',
      heroCtaPricing: 'Stripe Plans & Pricing',
      slogan: 'Intelligence and agility in every process',
    },
    PT: {
      navHome: 'Início',
      navFeatures: 'Recursos',
      navVideo: 'Vídeo Demo',
      navPricing: 'Preços',
      navAbout: 'Quem Somos',
      navSupport: 'Suporte',
      navContact: 'Contato',
      btnApk: 'Baixar APK',
      btnLogin: 'Entrar',
      btnPanel: 'Acessar Painel',
      btnTrial: 'Teste Grátis',
      heroBadge: 'GROQ LPU IA (< 450 MS) · YJS CRDT · FLUTTER OFFLINE-FIRST · STRIPE USD/BOB',
      heroTitlePrefix: 'Transforme Fluxos Rígidos em ',
      heroTitleHighlight: 'Ecossistemas BPM Inteligentes em Tempo Real',
      heroSubtitle:
        'Plataforma SaaS Multi-tenant desenvolvida pela SmartFlow Technologies S.R.L. Modele processos por voz e PDF com Llama 3, edite documentos em tempo real via WebSockets + Redis, preveja gargalos com ONNX e trabalhe offline em campo.',
      heroCtaPrimary: 'Iniciar Teste Grátis (14 Dias)',
      heroCtaVideo: 'Ver Vídeo Demo Interativo',
      heroCtaPricing: 'Planos e Assinatura Stripe',
      slogan: 'Inteligência e agilidade em cada processo',
    },
  };

  constructor(
    public auth: AuthService,
    private http: HttpClient,
    private subscriptionService: SubscriptionService,
    private router: Router,
    private cd: ChangeDetectorRef
  ) {}

  ngOnInit(): void {
    // Sincronizar tema con preferencia global del navegador
    this.isDark = !document.documentElement.classList.contains('theme-light');

    // Mantener Español como idioma principal (cambiable vía ?lang=EN|PT o selector superior)
    this.currentLang = 'ES';

    // Listeners reales de estado de red PWA, Scroll-Spy (window + body) y proximidad superior del cursor
    if (typeof window !== 'undefined') {
      window.addEventListener('online', this.handleNetworkChange);
      window.addEventListener('offline', this.handleNetworkChange);
      window.addEventListener('scroll', this.handleWindowScroll, { capture: true, passive: true });
      document.body?.addEventListener('scroll', this.handleWindowScroll, { passive: true });
      window.addEventListener('mousemove', this.handleWindowMouseMove, { passive: true });

      const params = new URLSearchParams(window.location.search);
      const qLang = params.get('lang')?.toUpperCase();
      if (qLang === 'ES' || qLang === 'EN' || qLang === 'PT') {
        this.currentLang = qLang;
      }
      const qLegal = params.get('legal');
      if (qLegal === 'terms' || qLegal === 'privacy' || qLegal === 'ley164') {
        this.openLegal(qLegal);
      }
      const qTab = params.get('tab');
      if (qTab === 'bpmn' || qTab === 'crdt' || qTab === 'onnx' || qTab === 'mobile') {
        this.selectHeroTab(qTab);
      }
      const qSec = params.get('section');
      if (qSec) {
        setTimeout(() => this.scrollTo(qSec), 250);
      }
    }

    // Rotación suave automática del preview del Hero cada 6s mientras heroAutoCycle está activo
    const tabs: HeroTab[] = ['bpmn', 'crdt', 'onnx', 'mobile'];
    this.heroCycleTimer = setInterval(() => {
      if (!this.heroAutoCycle) return;
      const idx = tabs.indexOf(this.activeHeroTab);
      this.activeHeroTab = tabs[(idx + 1) % tabs.length];
      this.cd.markForCheck();
    }, 6000);
  }

  ngOnDestroy(): void {
    if (this.heroCycleTimer) clearInterval(this.heroCycleTimer);
    if (this.videoTimer) clearInterval(this.videoTimer);
    if (typeof window !== 'undefined') {
      window.removeEventListener('online', this.handleNetworkChange);
      window.removeEventListener('offline', this.handleNetworkChange);
      window.removeEventListener('scroll', this.handleWindowScroll, true);
      document.body?.removeEventListener('scroll', this.handleWindowScroll);
      window.removeEventListener('mousemove', this.handleWindowMouseMove);
    }
  }

  private handleNetworkChange = () => {
    this.isOnline = navigator.onLine;
    this.cd.markForCheck();
  };

  private handleWindowScroll = () => {
    if (typeof window === 'undefined') return;
    const y = Math.max(
      window.scrollY || 0,
      document.documentElement?.scrollTop || 0,
      document.body?.scrollTop || 0
    );
    const totalScrollHeight = Math.max(
      document.body?.scrollHeight || 0,
      document.documentElement?.scrollHeight || 0
    );
    const docHeight = Math.max(1, totalScrollHeight - window.innerHeight);
    const nextProgress = Math.min(100, Math.round((y / docHeight) * 100));
    const nextScrolled = y > 40;

    if (y > this.lastScrollY + 4 && nextScrolled && !this.isPointerInHeader && !this.navPinned) {
      this.navRevealedByHover = false;
    }
    this.lastScrollY = y;

    let currentSec = this.navSections[0].id;
    for (const sec of this.navSections) {
      const el = document.getElementById(sec.id);
      if (el && el.getBoundingClientRect().top <= 170) {
        currentSec = sec.id;
      }
    }

    if (
      this.scrollProgress !== nextProgress ||
      this.isScrolledDown !== nextScrolled ||
      this.activeSectionId !== currentSec
    ) {
      this.scrollProgress = nextProgress;
      this.isScrolledDown = nextScrolled;
      this.activeSectionId = currentSec;
      if (!nextScrolled) {
        this.navRevealedByHover = false;
      }
      this.cd.markForCheck();
    }
  };

  private handleWindowMouseMove = (event: MouseEvent) => {
    if (!this.isScrolledDown || this.navPinned) return;
    if (event.clientY <= 24 && !this.navRevealedByHover) {
      this.navRevealedByHover = true;
      this.cd.markForCheck();
    } else if (event.clientY > 88 && !this.isPointerInHeader && this.navRevealedByHover && !this.mobileMenuOpen) {
      this.navRevealedByHover = false;
      this.cd.markForCheck();
    }
  };

  onHeaderMouseEnter(): void {
    this.isPointerInHeader = true;
    this.navRevealedByHover = true;
  }

  onHeaderMouseLeave(): void {
    this.isPointerInHeader = false;
    if (this.isScrolledDown && !this.navPinned && !this.mobileMenuOpen) {
      this.navRevealedByHover = false;
    }
  }

  get isNavbarVisible(): boolean {
    return !this.isScrolledDown || this.navRevealedByHover || this.navPinned || this.mobileMenuOpen;
  }

  get activeSectionLabel(): string {
    return this.navSections.find((s) => s.id === this.activeSectionId)?.label || 'Inicio';
  }

  toggleNavPin(): void {
    this.navPinned = !this.navPinned;
    if (this.navPinned) {
      this.navRevealedByHover = true;
    }
  }

  get txt() {
    return this.i18n[this.currentLang];
  }

  setLang(lang: LangCode): void {
    this.currentLang = lang;
  }

  toggleTheme(): void {
    this.isDark = !this.isDark;
    if (this.isDark) {
      document.documentElement.classList.remove('theme-light');
    } else {
      document.documentElement.classList.add('theme-light');
    }
    localStorage.setItem('bpm-theme-dark', JSON.stringify(this.isDark));
  }

  scrollTo(sectionId: string): void {
    this.mobileMenuOpen = false;
    this.activeSectionId = sectionId;
    if (!this.navPinned) {
      this.isPointerInHeader = false;
      this.navRevealedByHover = false;
    }
    const el = document.getElementById(sectionId);
    if (el) {
      el.scrollIntoView({ behavior: 'smooth', block: 'start' });
    }
  }

  selectHeroTab(tab: HeroTab): void {
    this.heroAutoCycle = false;
    this.activeHeroTab = tab;
  }

  // Interactive Video Controls
  toggleVideoPlay(): void {
    this.videoPlaying = !this.videoPlaying;
    if (this.videoPlaying) {
      this.startVideoLoop();
    } else if (this.videoTimer) {
      clearInterval(this.videoTimer);
      this.videoTimer = null;
    }
  }

  private startVideoLoop(): void {
    if (this.videoTimer) clearInterval(this.videoTimer);
    this.videoTimer = setInterval(() => {
      this.videoProgress += 1.2 * this.videoSpeed;
      if (this.videoProgress >= 100) {
        this.videoProgress = 0;
      }
      this.activeVideoScene = Math.min(3, Math.floor(this.videoProgress / 25));
      this.cd.markForCheck();
    }, 300);
  }

  jumpToVideoScene(idx: number): void {
    this.activeVideoScene = idx;
    this.videoProgress = idx * 25 + 2;
    if (!this.videoPlaying) {
      this.toggleVideoPlay();
    }
  }

  toggleVideoSpeed(): void {
    this.videoSpeed = this.videoSpeed === 1 ? 1.5 : 1;
  }

  get activeSceneData() {
    return this.videoScenes[this.activeVideoScene] || this.videoScenes[0];
  }

  // Gallery
  get activeGalleryItem() {
    return this.galleryItems.find((g) => g.id === this.activeGalleryTab) || this.galleryItems[0];
  }

  onGalleryImgError(event: Event): void {
    const img = event.target as HTMLImageElement;
    if (img) {
      img.style.display = 'none';
    }
  }

  // Pricing & ROI Helpers
  getPlanPrice(plan: PlanCard): number {
    if (this.currency === 'USD') {
      return this.billingCycle === 'MONTH' ? plan.precioMensualUsd : plan.precioAnualUsd;
    }
    return this.billingCycle === 'MONTH' ? plan.precioMensualBob : plan.precioAnualBob;
  }

  get roiHoursSaved(): number {
    return Math.round(this.roiMonthlyProcedures * 0.42 + this.roiUsers * 3.5);
  }

  get roiMoneySaved(): number {
    const baseUsd = Math.round(this.roiHoursSaved * 11.5);
    return this.currency === 'USD' ? baseUsd : Math.round(baseUsd * 6.96);
  }

  // Subscription Action (Stripe Checkout + Auth Flow)
  handleSelectPlan(plan: PlanCard): void {
    if (plan.codigo === 'STARTER') {
      this.goToRegistro('STARTER');
      return;
    }

    // If user is already logged in as ADMIN, directly launch Stripe Checkout
    const user = this.auth.usuario();
    if (this.auth.estaLogueado() && user?.rol === 'ADMINISTRADOR') {
      this.launchStripeCheckout(plan.codigo);
      return;
    }

    // Otherwise open Express Organization Onboarding + Stripe Modal
    this.selectedPlanForCheckout = plan;
    this.subError = '';
    this.subSuccessMsg = '';
    this.showSubscribeModal = true;
  }

  private launchStripeCheckout(planCodigo: 'PRO' | 'ENTERPRISE'): void {
    this.subLoading = true;
    this.subError = '';
    this.subscriptionService
      .createCheckout({
        plan: planCodigo,
        interval: this.billingCycle,
        currency: this.currency,
      })
      .subscribe({
        next: (res) => {
          this.subLoading = false;
          if (res?.url) {
            this.subSuccessMsg = 'Redirigiendo a la pasarela segura Stripe Checkout...';
            window.location.href = res.url;
          } else {
            this.router.navigate(['/admin'], { queryParams: { tab: 'suscripcion', plan: planCodigo } });
          }
          this.cd.markForCheck();
        },
        error: (err) => {
          this.subLoading = false;
          this.subError =
            err?.error?.message ||
            'No se pudo inicializar Stripe Checkout en este momento. Puedes completar el pago desde tu Panel Administrador (/admin).';
          this.cd.markForCheck();
        },
      });
  }

  submitExpressSubscribe(): void {
    if (!this.selectedPlanForCheckout) return;
    if (!this.subEmpresa.trim() || !this.subAdminName.trim() || !this.subEmail.trim() || this.subPassword.length < 6) {
      this.subError = 'Completa todos los campos (contraseña mínima de 6 caracteres).';
      return;
    }

    this.subLoading = true;
    this.subError = '';
    const planCode = this.selectedPlanForCheckout.codigo;

    this.auth
      .registroEmpresa({
        nombreEmpresa: this.subEmpresa.trim(),
        nombreAdmin: this.subAdminName.trim(),
        email: this.subEmail.trim(),
        password: this.subPassword,
        monedaPreferida: this.currency,
        planInicial: planCode,
      })
      .subscribe({
        next: () => {
          if (planCode === 'STARTER') {
            this.subLoading = false;
            this.showSubscribeModal = false;
            this.router.navigate(['/admin']);
            return;
          }
          this.subSuccessMsg = 'Organización creada exitosamente. Generando sesión de pago en Stripe...';
          this.launchStripeCheckout(planCode);
        },
        error: (err) => {
          this.subLoading = false;
          this.subError = err?.error?.message || 'Error al registrar la organización. Verifica si el correo ya existe.';
          this.cd.markForCheck();
        },
      });
  }

  goToLogin(): void {
    this.auth.prepareForFreshLogin();
    this.router.navigate(['/login']);
  }

  goToRegistro(planCode: string = 'STARTER'): void {
    this.auth.prepareForFreshLogin();
    this.router.navigate(['/registro'], {
      queryParams: { plan: planCode, currency: this.currency },
    });
  }

  goToUserDashboard(): void {
    const user = this.auth.usuario();
    if (!user) {
      this.router.navigate(['/login']);
      return;
    }
    const routesMap: Record<string, string> = {
      ADMINISTRADOR: '/admin',
      DISENADOR: '/designer',
      FUNCIONARIO: '/funcionario',
      CLIENTE: '/portal-cliente',
    };
    this.router.navigate([routesMap[user.rol] || '/funcionario']);
  }

  // Support Tools (7.3)
  generateRemoteSession(): void {
    const rand = Math.floor(1000 + Math.random() * 9000);
    const rand2 = Math.floor(1000 + Math.random() * 9000);
    this.remoteSessionCode = `SF-REM-${rand}-${rand2}`;
    this.remoteSessionCopied = false;
  }

  copyRemoteSession(): void {
    if (!this.remoteSessionCode || typeof navigator === 'undefined') return;
    navigator.clipboard?.writeText(this.remoteSessionCode);
    this.remoteSessionCopied = true;
    setTimeout(() => {
      this.remoteSessionCopied = false;
      this.cd.markForCheck();
    }, 2200);
  }

  get filteredFaqs(): FaqItem[] {
    const q = this.faqSearch.trim().toLowerCase();
    if (!q) return this.faqs;
    return this.faqs.filter(
      (f) =>
        f.question.toLowerCase().includes(q) ||
        f.answer.toLowerCase().includes(q) ||
        f.category.toLowerCase().includes(q)
    );
  }

  toggleFaq(id: string): void {
    this.openFaqId = this.openFaqId === id ? null : id;
  }

  // PWA Offline Simulator (7.4)
  toggleSimulatedOffline(): void {
    this.simulatedOffline = !this.simulatedOffline;
    if (this.simulatedOffline) {
      this.pwaPendingQueue += 1;
      this.pwaLastSync = 'Modo Offline activo · Guardando en IndexedDB / SQLite local';
    } else {
      this.pwaLastSync = 'Sincronización Sync Worker completada (0 pendientes)';
      this.pwaPendingQueue = 0;
    }
  }

  // Chatbot Support Widget (7.3 Auto-soporte progresivo)
  sendChatPrompt(quickText?: string): void {
    const text = (quickText ?? this.chatInput).trim();
    if (!text) return;

    const nowStr = new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
    this.chatMessages.push({ sender: 'user', text, time: nowStr });
    if (!quickText) this.chatInput = '';

    const lower = text.toLowerCase();
    let reply = '';
    let actionType: ChatMessage['actionType'] = null;

    if (lower.includes('no sincroniza') || lower.includes('offline') || lower.includes('sync')) {
      reply =
        'Diagnóstico Nivel 1 (Sync Worker Offline): Verifica que el indicador de red esté activo y pulsa "Forzar Lote PENDING_SYNC" en tu app Flutter. Si el token JWT expiró en campo, la app lo renovará automáticamente. ¿Deseas adjuntar los logs locales a un ticket Nivel 2?';
      actionType = 'offline_guide';
    } else if (lower.includes('504') || lower.includes('error') || lower.includes('caida') || lower.includes('lento')) {
      reply =
        'Diagnóstico Nivel 1/2 (Gateway Timeout / Error 504): Detectamos posible saturación en microservicios externos. Puedo escalar tu caso directamente al Ingeniero Nivel 3 o generar un código de Soporte Remoto "One-Click" ahora mismo.';
      actionType = 'oneclick';
    } else if (lower.includes('precio') || lower.includes('plan') || lower.includes('stripe') || lower.includes('suscrib')) {
      reply =
        'Ofrecemos Starter Gratis (14 días), Pro Business ($49 USD / Bs. 340 mes) y Enterprise ($149 USD / Bs. 1,030 mes) con 20% de descuento anual vía Stripe Checkout. ¿Te llevo a la comparativa de planes?';
      actionType = 'pricing';
    } else if (lower.includes('humano') || lower.includes('agente') || lower.includes('ticket')) {
      reply =
        'Derivación Progresiva iniciada (Nivel 1 -> Nivel 2 Help-Desk). Tiempo máximo de respuesta: <= 8 horas hábiles (<= 2 h para planes Pro/Enterprise). Haz clic abajo para formalizar tu ticket con contexto del navegador.';
      actionType = 'ticket';
    } else {
      reply =
        'Gracias por consultar con SmartFlow IA. Puedo ayudarte con: 1) Resolución guiada ("no sincroniza", "error 504"), 2) Suscripciones Stripe USD/BOB, o 3) Escalamiento a soporte técnico Nivel 2/3.';
      actionType = 'ticket';
    }

    setTimeout(() => {
      this.chatMessages.push({
        sender: 'bot',
        text: reply,
        time: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
        actionType,
      });
      this.cd.markForCheck();
    }, 280);
  }

  handleChatAction(actionType: ChatMessage['actionType']): void {
    if (actionType === 'pricing') {
      this.chatbotOpen = false;
      this.scrollTo('precios');
    } else if (actionType === 'oneclick') {
      this.activeSupportTier = 3;
      this.generateRemoteSession();
      this.chatbotOpen = false;
      this.scrollTo('soporte');
    } else if (actionType === 'offline_guide') {
      this.activeSupportTier = 1;
      this.chatbotOpen = false;
      this.scrollTo('mejoras');
    } else if (actionType === 'ticket') {
      this.activeSupportTier = 2;
      this.contactPlan = 'Soporte Técnico Nivel 2 (Derivación Chatbot)';
      this.contactMessage = 'Solicitud derivada desde Asistente IA de Auto-Soporte Progresivo (Logs de sesión adjuntos).';
      this.chatbotOpen = false;
      this.scrollTo('contacto');
    }
  }

  // Contact Form Submit (Real Backend Persistence + Gmail SMTP + Public Tracking)
  submitContactForm(): void {
    this.contactError = '';
    const nombre = this.contactName.trim();
    const empresa = this.contactCompany.trim();
    const email = this.contactEmail.trim();
    const mensaje = this.contactMessage.trim();

    if (!nombre || !email || !mensaje) {
      this.contactError = 'Por favor ingresa tu nombre, correo corporativo y mensaje.';
      return;
    }

    this.contactSending = true;
    this.cd.markForCheck();

    this.http
      .post<{ codigoSeguimiento: string; emailEnviado: boolean }>(
        `${environment.apiUrl}/auth/contacto-landing`,
        {
          nombre,
          empresa,
          email,
          planInteres: this.contactPlan,
          mensaje,
        }
      )
      .subscribe({
        next: (res) => {
          this.contactSending = false;
          this.contactSubmittedTicket = res.codigoSeguimiento;
          this.contactEmailSent = !!res.emailEnviado;
          this.contactLastSubmitted = {
            name: nombre,
            company: empresa,
            email,
            plan: this.contactPlan,
            message: mensaje,
          };
          this.cd.markForCheck();
        },
        error: (err) => {
          this.contactSending = false;
          this.contactError =
            err?.error?.message ||
            'No se pudo registrar tu solicitud o enviar el correo de confirmación. Verifica que el backend (:8080) esté activo e intenta nuevamente.';
          this.cd.markForCheck();
        },
      });
  }

  resetContactForm(): void {
    this.contactSubmittedTicket = '';
    this.contactEmailSent = false;
    this.contactLastSubmitted = null;
    this.contactMessage = '';
    this.contactError = '';
  }

  openLegal(tab: LegalTab): void {
    this.activeLegalTab = tab;
    this.showLegalModal = true;
  }
}
