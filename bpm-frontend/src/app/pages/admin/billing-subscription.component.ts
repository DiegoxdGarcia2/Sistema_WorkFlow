import { Component, OnInit, inject, signal, computed } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import {
  SubscriptionService,
  PlanCatalogItem,
  HistorialSuscripcionItem,
} from '../../services/subscription.service';
import { AuthService } from '../../services/auth.service';

interface PendingCheckoutData {
  sessionId: string;
  plan: PlanCatalogItem;
  interval: 'MONTH' | 'YEAR';
  currency: 'USD' | 'BOB';
  monto: number;
}

@Component({
  selector: 'app-billing-subscription',
  standalone: true,
  imports: [CommonModule, FormsModule],
  template: `
    <div class="space-y-6 animate-in fade-in duration-300">
      @if (bannerMsg()) {
        <div class="p-4 rounded-2xl border flex items-center justify-between gap-4"
             [class]="bannerType() === 'success'
               ? 'bg-emerald-500/10 border-emerald-500/30 text-emerald-300'
               : 'bg-amber-500/10 border-amber-500/30 text-amber-300'">
          <span class="text-xs font-bold flex items-center gap-2">
            <span class="material-symbols-outlined text-base">{{ bannerType() === 'success' ? 'check_circle' : 'info' }}</span>
            {{ bannerMsg() }}
          </span>
          <button (click)="bannerMsg.set('')" class="text-xs opacity-70 hover:opacity-100 cursor-pointer">
            <span class="material-symbols-outlined text-sm align-middle">close</span>
          </button>
        </div>
      }

      @if (subSvc.status(); as st) {
        <!-- NAVEGACIÓN DE SUB-SECCIONES (SIEMPRE VISIBLE ARRIBA) -->
        <div class="flex flex-wrap items-center justify-between gap-3 p-2 rounded-2xl bg-slate-900/50 border border-slate-800">
          <div class="flex flex-wrap items-center gap-2">
            <button type="button" (click)="viewMode.set('plans')"
                    class="px-4 py-2.5 rounded-xl text-xs font-bold transition-all flex items-center gap-2 cursor-pointer"
                    [class]="viewMode() === 'plans' ? 'bg-indigo-600 text-white shadow-lg' : 'text-slate-400 hover:text-white hover:bg-white/5'">
              <span class="material-symbols-outlined text-base">workspace_premium</span>
              Planes y Cuotas
            </button>
            <button type="button" (click)="viewMode.set('history')"
                    class="px-4 py-2.5 rounded-xl text-xs font-bold transition-all flex items-center gap-2 cursor-pointer"
                    [class]="viewMode() === 'history' ? 'bg-indigo-600 text-white shadow-lg' : 'text-slate-400 hover:text-white hover:bg-white/5'">
              <span class="material-symbols-outlined text-base">receipt_long</span>
              Historial de Pagos y Facturas
              <span class="px-2 py-0.5 rounded-full text-[10px] font-black"
                    [class]="viewMode() === 'history' ? 'bg-white/20 text-white' : 'bg-indigo-500/15 text-indigo-400'">
                {{ st.historial.length }}
              </span>
            </button>
          </div>

          <div class="px-3 py-1.5 rounded-xl text-[11px] font-bold flex items-center gap-2"
               [class]="st.stripeLiveMode ? 'bg-emerald-500/15 text-emerald-300 border border-emerald-500/30' : 'bg-amber-500/15 text-amber-300 border border-amber-500/30'">
            <span class="material-symbols-outlined text-sm">{{ st.stripeLiveMode ? 'verified' : 'credit_score' }}</span>
            {{ st.stripeLiveMode ? 'Stripe Checkout Live Conectado' : 'Pasarela Checkout Integrada (Test)' }}
          </div>
        </div>

        <!-- HEADER PLAN ACTUAL -->
        <div class="p-7 rounded-[2rem] border border-white/10 bg-slate-900/50 backdrop-blur-xl shadow-2xl flex flex-wrap items-center justify-between gap-6">
          <div>
            <div class="flex items-center gap-2.5 mb-2 flex-wrap">
              <span class="px-3 py-1 rounded-full text-[10px] font-black uppercase tracking-widest bg-indigo-500/20 text-indigo-300 border border-indigo-500/30">
                Plan {{ st.tenant.planSuscripcion }}
              </span>
              <span class="px-3 py-1 rounded-full text-[10px] font-black uppercase tracking-widest"
                    [class]="st.tenant.estadoSuscripcion === 'ACTIVE'
                      ? 'bg-emerald-500/15 text-emerald-300 border border-emerald-500/30'
                      : 'bg-amber-500/15 text-amber-300 border border-amber-500/30'">
                {{ st.tenant.estadoSuscripcion }}
              </span>
            </div>
            <h3 class="text-2xl font-black text-white">{{ st.tenant.nombre }}</h3>
            <p class="text-xs text-slate-400 mt-1">
              Moneda preferida: <strong class="text-slate-200">{{ st.tenant.monedaPreferida || 'USD' }}</strong>
              · Ciclo: <strong class="text-slate-200">{{ st.tenant.intervaloFacturacion === 'YEAR' ? 'Anual' : 'Mensual' }}</strong>
              @if (st.tenant.fechaFinPeriodoActual) {
                · Renovación: <strong class="text-slate-200">{{ st.tenant.fechaFinPeriodoActual | date:'dd MMM yyyy' }}</strong>
              }
            </p>
          </div>

          <div class="flex flex-wrap items-center gap-3">
            <button (click)="viewMode.set('history')"
                    class="px-4 py-3 rounded-2xl bg-indigo-500/15 hover:bg-indigo-500/25 border border-indigo-500/30 text-xs font-bold text-indigo-300 transition-all cursor-pointer flex items-center gap-2">
              <span class="material-symbols-outlined text-base">receipt_long</span>
              Ver Pagos ({{ st.historial.length }})
            </button>
            <button (click)="abrirPortalStripe()" [disabled]="processing()"
                    class="px-5 py-3 rounded-2xl bg-slate-800 hover:bg-slate-700 border border-white/10 text-xs font-bold text-slate-200 transition-all cursor-pointer flex items-center gap-2">
              <span class="material-symbols-outlined text-base">credit_card</span>
              Portal de Facturación Stripe
            </button>
            @if (st.tenant.planSuscripcion !== 'STARTER') {
              <button (click)="toggleCancelacion(!st.tenant.cancelarAlFinalizarPeriodo)" [disabled]="processing()"
                      class="px-5 py-3 rounded-2xl text-xs font-bold transition-all cursor-pointer border"
                      [class]="st.tenant.cancelarAlFinalizarPeriodo
                        ? 'bg-emerald-500/15 border-emerald-500/30 text-emerald-300 hover:bg-emerald-500/25'
                        : 'bg-red-500/10 border-red-500/20 text-red-300 hover:bg-red-500/20'">
                {{ st.tenant.cancelarAlFinalizarPeriodo ? 'Reactivar Renovación' : 'Cancelar al Fin de Periodo' }}
              </button>
            }
          </div>
        </div>

        @if (viewMode() === 'plans') {
          <!-- MEDIDORES DE CUOTAS -->
          <div class="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-5">
            @for (meter of quotaMeters(); track meter.label) {
              <div class="p-5 rounded-3xl border border-white/5 bg-slate-900/40">
                <div class="flex justify-between items-center mb-2">
                  <span class="text-[10px] font-black uppercase tracking-widest text-slate-400">{{ meter.label }}</span>
                  <span class="text-xs font-black text-white">{{ meter.usedLabel }} / {{ meter.limitLabel }}</span>
                </div>
                <div class="h-2 rounded-full bg-slate-800 overflow-hidden">
                  <div class="h-full rounded-full transition-all duration-500"
                       [style.width.%]="meter.percent"
                       [class]="meter.percent > 85 ? 'bg-red-500' : (meter.percent > 60 ? 'bg-amber-400' : 'bg-indigo-500')">
                  </div>
                </div>
              </div>
            }
          </div>

          <!-- CONTROLES MULTI-MONEDA Y CICLO -->
          <div class="flex flex-wrap items-center justify-between gap-4 p-4 rounded-2xl bg-slate-900/40 border border-slate-800">
            <div class="flex items-center gap-2 flex-wrap">
              <span class="text-[10px] font-black uppercase tracking-widest text-slate-400 mr-2">Moneda de Cobro:</span>
              <button (click)="currency.set('USD')"
                      class="px-4 py-2 rounded-xl text-xs font-bold transition-all cursor-pointer flex items-center gap-1.5"
                      [class]="currency() === 'USD' ? 'bg-indigo-600 text-white shadow-lg' : 'bg-slate-800 text-slate-400 hover:text-white'">
                <span class="material-symbols-outlined text-sm">public</span>
                USD ($) Internacional
              </button>
              <button (click)="currency.set('BOB')"
                      class="px-4 py-2 rounded-xl text-xs font-bold transition-all cursor-pointer flex items-center gap-1.5"
                      [class]="currency() === 'BOB' ? 'bg-emerald-600 text-white shadow-lg' : 'bg-slate-800 text-slate-400 hover:text-white'">
                <span class="material-symbols-outlined text-sm">payments</span>
                BOB (Bs.) Bolivia
              </button>
            </div>

            <div class="flex items-center gap-2">
              <span class="text-[10px] font-black uppercase tracking-widest text-slate-400 mr-2">Ciclo:</span>
              <button (click)="interval.set('MONTH')"
                      class="px-4 py-2 rounded-xl text-xs font-bold transition-all cursor-pointer"
                      [class]="interval() === 'MONTH' ? 'bg-indigo-600 text-white' : 'bg-slate-800 text-slate-400 hover:text-white'">
                Mensual
              </button>
              <button (click)="interval.set('YEAR')"
                      class="px-4 py-2 rounded-xl text-xs font-bold transition-all cursor-pointer"
                      [class]="interval() === 'YEAR' ? 'bg-indigo-600 text-white' : 'bg-slate-800 text-slate-400 hover:text-white'">
                Anual <span class="ml-1 text-[10px] px-1.5 py-0.5 rounded bg-emerald-500/20 text-emerald-300">-20%</span>
              </button>
            </div>
          </div>

          <!-- TABLA DE PRECIOS -->
          <div class="grid grid-cols-1 lg:grid-cols-3 gap-6">
            @for (plan of st.planes; track plan.codigo) {
              <div class="p-7 rounded-[2rem] border flex flex-col justify-between transition-all"
                   [class]="st.tenant.planSuscripcion === plan.codigo
                     ? 'border-indigo-500 bg-indigo-500/[0.07] shadow-2xl shadow-indigo-500/10'
                     : 'border-white/10 bg-slate-900/40 hover:border-white/20'">
                <div>
                  <div class="flex items-center justify-between mb-3">
                    <h4 class="text-lg font-black text-white">{{ plan.nombreComercial }}</h4>
                    @if (st.tenant.planSuscripcion === plan.codigo) {
                      <span class="px-2.5 py-1 rounded-full text-[9px] font-black uppercase bg-indigo-500 text-white">Actual</span>
                    }
                  </div>
                  <div class="mb-6">
                    <span class="text-3xl font-black text-white">{{ formatPrecio(plan) }}</span>
                    <span class="text-xs text-slate-400"> / {{ interval() === 'YEAR' ? 'año' : 'mes' }}</span>
                  </div>
                  <ul class="space-y-2.5 text-xs text-slate-300 mb-6">
                    <li class="flex items-center gap-2"><span class="material-symbols-outlined text-sm text-indigo-400">group</span> Usuarios internos: <strong>{{ plan.maxUsuarios < 0 ? 'Ilimitados' : plan.maxUsuarios }}</strong></li>
                    <li class="flex items-center gap-2"><span class="material-symbols-outlined text-sm text-amber-400">bolt</span> Políticas activas: <strong>{{ plan.maxPoliticasActivas < 0 ? 'Ilimitadas' : plan.maxPoliticasActivas }}</strong></li>
                    <li class="flex items-center gap-2"><span class="material-symbols-outlined text-sm text-sky-400">description</span> Trámites/mes: <strong>{{ plan.maxTramitesMes < 0 ? 'Ilimitados' : plan.maxTramitesMes }}</strong></li>
                    <li class="flex items-center gap-2"><span class="material-symbols-outlined text-sm text-emerald-400">cloud_done</span> Storage S3: <strong>{{ formatBytes(plan.maxStorageBytes) }}</strong></li>
                  </ul>
                  <div class="flex flex-wrap gap-1.5 mb-6">
                    @for (feat of plan.features; track feat) {
                      <span class="px-2 py-0.5 rounded-md bg-white/5 border border-white/10 text-[9px] font-bold text-slate-300">{{ feat }}</span>
                    }
                  </div>
                </div>

                <button (click)="seleccionarPlan(plan)"
                        [disabled]="processing() || (plan.codigo === 'STARTER' && st.tenant.planSuscripcion === 'STARTER' && st.tenant.monedaPreferida === currency() && st.tenant.intervaloFacturacion === interval())"
                        class="w-full py-3.5 rounded-2xl text-xs font-black transition-all cursor-pointer flex items-center justify-center gap-2 disabled:bg-slate-800 disabled:text-slate-400 disabled:border disabled:border-slate-700 disabled:shadow-none disabled:cursor-not-allowed"
                        [class]="plan.codigo === 'ENTERPRISE'
                          ? 'bg-gradient-to-r from-indigo-500 to-sky-500 text-white shadow-xl'
                          : 'bg-indigo-600 hover:bg-indigo-500 text-white'">
                  @if (plan.codigo !== 'STARTER') {
                    <span class="material-symbols-outlined text-base">lock</span>
                  }
                  {{ getPlanButtonLabel(plan, st.tenant.planSuscripcion) }}
                </button>
              </div>
            }
          </div>
        }

        <!-- HISTORIAL DE PAGOS Y SUSCRIPCIONES PAGADAS (Visible en modo 'history' arriba Y en 'plans' abajo) -->
        @if (viewMode() === 'history' || viewMode() === 'plans') {
          <div class="rounded-3xl border border-slate-800/60 bg-slate-900/40 p-6 space-y-5">
            <div class="flex flex-wrap items-center justify-between gap-4">
              <div>
                <h4 class="text-base font-black text-white flex items-center gap-2">
                  <span class="material-symbols-outlined text-lg text-indigo-400">receipt_long</span>
                  Historial de Pagos, Suscripciones Pagadas y Facturas
                </h4>
                <p class="text-xs text-slate-400 mt-0.5">Registro consolidado de transacciones y comprobantes generados por Stripe Billing.</p>
              </div>
              <div class="flex items-center gap-3">
                <span class="px-3 py-1.5 rounded-xl bg-emerald-500/10 border border-emerald-500/20 text-xs font-bold text-emerald-300">
                  Pagos aprobados: {{ totalPagosAprobados() }}
                </span>
              </div>
            </div>

            <div class="overflow-x-auto">
              <table class="w-full text-left text-xs">
                <thead>
                  <tr class="border-b border-slate-800 text-[10px] uppercase tracking-wider text-slate-500">
                    <th class="py-3 px-4">Nro. Factura</th>
                    <th class="py-3 px-4">Fecha</th>
                    <th class="py-3 px-4">Plan / Método de Pago</th>
                    <th class="py-3 px-4">Monto</th>
                    <th class="py-3 px-4">Estado</th>
                    <th class="py-3 px-4 text-right">Comprobante</th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-slate-800/50">
                  @for (h of st.historial; track h.id) {
                    <tr class="hover:bg-white/[0.02] transition-colors">
                      <td class="py-3.5 px-4 font-mono font-bold text-indigo-400">
                        {{ h.stripeInvoiceId || ('INV-' + h.id.substring(0, 8).toUpperCase()) }}
                      </td>
                      <td class="py-3.5 px-4 text-slate-400">{{ h.fecha | date:'dd MMM yyyy HH:mm' }}</td>
                      <td class="py-3.5 px-4">
                        <div class="text-slate-200 font-semibold">{{ h.detalle || h.plan }}</div>
                        @if (h.cardLast4) {
                          <div class="text-[10px] text-slate-500 mt-0.5 font-mono">
                            {{ h.cardBrand || 'Tarjeta' }} •••• {{ h.cardLast4 }} @if (h.nitFacturacion) { · NIT {{ h.nitFacturacion }} }
                          </div>
                        }
                      </td>
                      <td class="py-3.5 px-4 font-mono font-bold text-white">
                        {{ h.moneda === 'BOB' ? 'Bs.' : '$' }} {{ h.monto }} {{ h.moneda }}
                      </td>
                      <td class="py-3.5 px-4">
                        <span class="px-2.5 py-1 rounded-md text-[10px] font-black uppercase"
                              [class]="h.estado === 'FAILED'
                                ? 'bg-red-500/15 text-red-300'
                                : (h.estado === 'PENDING'
                                    ? 'bg-amber-500/15 text-amber-300'
                                    : (h.estado === 'TRIAL_START' ? 'bg-indigo-500/15 text-indigo-300' : 'bg-emerald-500/15 text-emerald-300'))">
                          {{ h.estado }}
                        </span>
                      </td>
                      <td class="py-3.5 px-4 text-right">
                        <div class="inline-flex items-center justify-end flex-wrap gap-2">
                          @if (h.estado === 'PENDING' && h.hostedInvoiceUrl) {
                            <a [href]="h.hostedInvoiceUrl" target="_blank"
                               class="px-3 py-1.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-[11px] font-bold inline-flex items-center gap-1">
                              <span>Pagar en Stripe</span>
                              <span class="material-symbols-outlined text-xs">open_in_new</span>
                            </a>
                            @if (h.stripeSessionId) {
                              <button type="button" (click)="verificarPagoPendiente(h.stripeSessionId!)" [disabled]="processing()"
                                      class="px-3 py-1.5 rounded-xl bg-amber-500/15 hover:bg-amber-500/25 border border-amber-500/30 text-amber-300 text-[11px] font-bold cursor-pointer inline-flex items-center gap-1">
                                <span class="material-symbols-outlined text-xs">sync</span>
                                Verificar Pago
                              </button>
                            }
                          } @else {
                            <button type="button" (click)="selectedInvoice.set(h)"
                                    class="px-3 py-1.5 rounded-xl bg-indigo-500/15 hover:bg-indigo-500/25 border border-indigo-500/30 text-indigo-300 text-[11px] font-bold cursor-pointer inline-flex items-center gap-1">
                              <span class="material-symbols-outlined text-sm">description</span>
                              Ver Factura
                            </button>
                            @if (h.invoicePdf || h.hostedInvoiceUrl) {
                              <a [href]="h.invoicePdf || h.hostedInvoiceUrl" target="_blank"
                                 class="px-3 py-1.5 rounded-xl bg-emerald-500/15 hover:bg-emerald-500/25 border border-emerald-500/30 text-emerald-300 text-[11px] font-bold inline-flex items-center gap-1">
                                <span>Factura Stripe</span>
                                <span class="material-symbols-outlined text-xs">open_in_new</span>
                              </a>
                            }
                          }
                        </div>
                      </td>
                    </tr>
                  } @empty {
                    <tr><td colspan="6" class="py-8 text-center text-slate-500">Aún no hay pagos ni facturas registradas para este Tenant.</td></tr>
                  }
                </tbody>
              </table>
            </div>
          </div>
        }
      }
    </div>

    <!-- MODAL: PASARELA DE PAGO INTERACTIVA STRIPE CHECKOUT -->
    @if (pendingCheckout(); as pc) {
      <div class="fixed inset-0 z-[130] flex items-center justify-center bg-slate-950/85 backdrop-blur-md p-4 overflow-y-auto">
        <div class="w-full max-w-4xl rounded-[2rem] border border-slate-800 bg-slate-900 shadow-2xl overflow-hidden grid grid-cols-1 md:grid-cols-12 my-auto">
          <!-- COLUMNA IZQUIERDA: RESUMEN DE COMPRA -->
          <div class="md:col-span-5 p-8 border-b md:border-b-0 md:border-r border-slate-800 bg-slate-950/60 flex flex-col justify-between space-y-6">
            <div class="space-y-5">
              <div class="flex items-center justify-between">
                <div class="flex items-center gap-2.5">
                  <div class="w-9 h-9 rounded-xl bg-indigo-600 text-white flex items-center justify-center font-black">
                    <span class="material-symbols-outlined text-lg">bolt</span>
                  </div>
                  <div>
                    <span class="text-xs font-black text-white block">BPM Inteligente</span>
                    <span class="text-[10px] font-bold uppercase tracking-widest text-amber-400">Stripe Checkout Sandbox</span>
                  </div>
                </div>
                <button (click)="pendingCheckout.set(null)" class="text-slate-400 hover:text-white cursor-pointer">
                  <span class="material-symbols-outlined text-lg">close</span>
                </button>
              </div>

              <div>
                <p class="text-xs text-slate-400">Suscripción empresarial para</p>
                <p class="text-sm font-black text-white mt-0.5">{{ subSvc.status()?.tenant?.nombre }}</p>
              </div>

              <div class="p-4 rounded-2xl bg-slate-900/60 border border-slate-800 space-y-3">
                <div class="flex justify-between items-start">
                  <div>
                    <p class="text-sm font-black text-white">{{ pc.plan.nombreComercial }}</p>
                    <p class="text-[11px] text-slate-400">Facturación {{ pc.interval === 'YEAR' ? 'Anual (-20%)' : 'Mensual' }}</p>
                  </div>
                  <span class="text-sm font-black text-white">{{ formatMoney(pc.monto, pc.currency) }}</span>
                </div>
                <div class="pt-3 border-t border-slate-800 flex justify-between items-center">
                  <span class="text-xs font-bold text-slate-400">Total a pagar hoy</span>
                  <span class="text-xl font-black text-indigo-400">{{ formatMoney(pc.monto, pc.currency) }}</span>
                </div>
              </div>
            </div>

            <div class="text-[11px] text-slate-500 flex items-center gap-2">
              <span class="material-symbols-outlined text-sm text-emerald-400">verified_user</span>
              <span>Pago cifrado con TLS · Emisión automática de factura e historial en tiempo real.</span>
            </div>
          </div>

          <!-- COLUMNA DERECHA: FORMULARIO DE TARJETA -->
          <div class="md:col-span-7 p-8 space-y-4">
            <div class="flex items-center justify-between">
              <h3 class="text-base font-black text-white flex items-center gap-2">
                <span class="material-symbols-outlined text-lg text-indigo-400">credit_card</span>
                Pagar con Tarjeta
              </h3>
              <button type="button" (click)="autocompletarTarjetaPrueba()"
                      class="px-3 py-1.5 rounded-xl bg-indigo-500/15 hover:bg-indigo-500/25 border border-indigo-500/30 text-indigo-300 text-[11px] font-bold cursor-pointer">
                Autocompletar Tarjeta Test (4242)
              </button>
            </div>

            @if (checkoutError()) {
              <div class="p-3 rounded-xl bg-red-500/10 border border-red-500/30 text-red-300 text-xs font-semibold">
                {{ checkoutError() }}
              </div>
            }

            <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div>
                <label class="block text-[10px] font-bold uppercase text-slate-400 mb-1">Correo de Facturación</label>
                <input [(ngModel)]="cardForm.email" type="email" placeholder="facturacion@empresa.com"
                       class="w-full px-3.5 py-2.5 rounded-xl bg-slate-950 border border-slate-800 text-xs text-slate-200 outline-none focus:border-indigo-500">
              </div>
              <div>
                <label class="block text-[10px] font-bold uppercase text-slate-400 mb-1">NIT / CI Tributario</label>
                <input [(ngModel)]="cardForm.nit" type="text" placeholder="Ej. 1020304050"
                       class="w-full px-3.5 py-2.5 rounded-xl bg-slate-950 border border-slate-800 text-xs text-slate-200 outline-none focus:border-indigo-500">
              </div>
            </div>

            <div>
              <label class="block text-[10px] font-bold uppercase text-slate-400 mb-1">Número de Tarjeta</label>
              <div class="relative">
                <input [(ngModel)]="cardForm.number" name="cc-number" autocomplete="cc-number" maxlength="19" placeholder="4242 4242 4242 4242"
                       class="w-full px-3.5 py-2.5 pr-20 rounded-xl bg-slate-950 border border-slate-800 text-xs font-mono text-slate-200 outline-none focus:border-indigo-500">
                <span class="absolute right-3 top-1/2 -translate-y-1/2 text-[10px] font-black uppercase px-2 py-0.5 rounded bg-indigo-500/15 text-indigo-300">
                  {{ detectarMarcaTarjeta() }}
                </span>
              </div>
            </div>

            <div class="grid grid-cols-2 gap-3">
              <div>
                <label class="block text-[10px] font-bold uppercase text-slate-400 mb-1">Vencimiento (MM/AA)</label>
                <input [(ngModel)]="cardForm.expiry" name="cc-exp" autocomplete="cc-exp" maxlength="5" placeholder="12/28"
                       class="w-full px-3.5 py-2.5 rounded-xl bg-slate-950 border border-slate-800 text-xs font-mono text-slate-200 outline-none focus:border-indigo-500">
              </div>
              <div>
                <label class="block text-[10px] font-bold uppercase text-slate-400 mb-1">Código CVC</label>
                <input [(ngModel)]="cardForm.cvc" name="cc-csc" autocomplete="cc-csc" maxlength="4" type="text" placeholder="424"
                       class="w-full px-3.5 py-2.5 rounded-xl bg-slate-950 border border-slate-800 text-xs font-mono text-slate-200 outline-none focus:border-indigo-500">
              </div>
            </div>

            <div>
              <label class="block text-[10px] font-bold uppercase text-slate-400 mb-1">Titular de la Tarjeta</label>
              <input [(ngModel)]="cardForm.holder" type="text" placeholder="Nombre completo como figura en la tarjeta"
                     class="w-full px-3.5 py-2.5 rounded-xl bg-slate-950 border border-slate-800 text-xs text-slate-200 outline-none focus:border-indigo-500">
            </div>

            <div class="flex gap-3 pt-2">
              <button type="button" (click)="pendingCheckout.set(null)" [disabled]="processing()"
                      class="px-5 py-3 rounded-xl bg-slate-800 text-xs font-bold text-slate-300 cursor-pointer">
                Cancelar
              </button>
              <button type="button" (click)="confirmarPagoCheckout()" [disabled]="processing()"
                      class="flex-1 py-3 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-xs font-black shadow-xl cursor-pointer inline-flex items-center justify-center gap-2 disabled:opacity-50">
                <span class="material-symbols-outlined text-base">{{ processing() ? 'progress_activity' : 'lock' }}</span>
                {{ processing() ? 'Procesando cobro...' : ('Pagar ' + formatMoney(pc.monto, pc.currency)) }}
              </button>
            </div>
          </div>
        </div>
      </div>
    }

    <!-- MODAL: COMPROBANTE / FACTURA DE SUSCRIPCIÓN -->
    @if (selectedInvoice(); as inv) {
      <div class="fixed inset-0 z-[135] flex items-center justify-center bg-slate-950/85 backdrop-blur-md p-4">
        <div class="w-full max-w-lg rounded-[2rem] border border-slate-800 bg-slate-900 shadow-2xl p-8 space-y-5">
          <div class="flex items-start justify-between border-b border-slate-800 pb-4">
            <div>
              <span class="text-[10px] font-black uppercase tracking-widest text-indigo-400">Comprobante Oficial SaaS</span>
              <h3 class="text-xl font-black text-white mt-0.5">
                {{ inv.stripeInvoiceId || ('INV-' + inv.id.substring(0, 8).toUpperCase()) }}
              </h3>
            </div>
            <span class="px-3 py-1 rounded-full text-[10px] font-black uppercase bg-emerald-500/15 text-emerald-300 border border-emerald-500/30">
              {{ inv.estado }}
            </span>
          </div>

          <div class="grid grid-cols-2 gap-4 text-xs bg-slate-950/60 p-4 rounded-2xl border border-slate-800">
            <div>
              <span class="text-[10px] text-slate-500 uppercase font-bold block">Empresa / Tenant</span>
              <strong class="text-white">{{ subSvc.status()?.tenant?.nombre }}</strong>
            </div>
            <div>
              <span class="text-[10px] text-slate-500 uppercase font-bold block">Fecha de Emisión</span>
              <strong class="text-white">{{ inv.fecha | date:'dd MMM yyyy HH:mm' }}</strong>
            </div>
            <div>
              <span class="text-[10px] text-slate-500 uppercase font-bold block">Plan Contratado</span>
              <strong class="text-white">{{ inv.plan }} ({{ inv.intervalo === 'YEAR' ? 'Anual' : 'Mensual' }})</strong>
            </div>
            <div>
              <span class="text-[10px] text-slate-500 uppercase font-bold block">Importe Pagado</span>
              <strong class="text-emerald-400 text-sm">{{ inv.moneda === 'BOB' ? 'Bs.' : '$' }} {{ inv.monto }} {{ inv.moneda }}</strong>
            </div>
            @if (inv.cardLast4) {
              <div>
                <span class="text-[10px] text-slate-500 uppercase font-bold block">Método de Pago</span>
                <strong class="text-white font-mono">{{ inv.cardBrand || 'Tarjeta' }} •••• {{ inv.cardLast4 }}</strong>
              </div>
            }
            @if (inv.nitFacturacion) {
              <div>
                <span class="text-[10px] text-slate-500 uppercase font-bold block">NIT / CI Facturación</span>
                <strong class="text-white font-mono">{{ inv.nitFacturacion }}</strong>
              </div>
            }
            <div class="col-span-2">
              <span class="text-[10px] text-slate-500 uppercase font-bold block">Detalle</span>
              <span class="text-slate-300">{{ inv.detalle }}</span>
            </div>
          </div>

          <div class="flex justify-end gap-3">
            <button type="button" (click)="selectedInvoice.set(null)"
                    class="px-5 py-2.5 rounded-xl bg-slate-800 text-xs font-bold text-slate-200 cursor-pointer">
              Cerrar
            </button>
            <button type="button" (click)="imprimirRecibo()"
                    class="px-5 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-xs font-black cursor-pointer inline-flex items-center gap-1.5">
              <span class="material-symbols-outlined text-base">print</span>
              Imprimir / Guardar PDF
            </button>
          </div>
        </div>
      </div>
    }
  `,
})
export class BillingSubscriptionComponent implements OnInit {
  subSvc = inject(SubscriptionService);
  private auth = inject(AuthService);
  private route = inject(ActivatedRoute);
  private router = inject(Router);

  viewMode = signal<'plans' | 'history'>('plans');
  currency = signal<'USD' | 'BOB'>('USD');
  interval = signal<'MONTH' | 'YEAR'>('MONTH');
  processing = signal(false);
  bannerMsg = signal('');
  bannerType = signal<'success' | 'info'>('success');

  pendingCheckout = signal<PendingCheckoutData | null>(null);
  selectedInvoice = signal<HistorialSuscripcionItem | null>(null);
  checkoutError = signal('');

  cardForm = {
    email: '',
    nit: '',
    number: '',
    expiry: '',
    cvc: '',
    holder: '',
  };

  totalPagosAprobados = computed(() => {
    const list = this.subSvc.status()?.historial || [];
    return list.filter((h) => h.estado === 'PAID' || h.estado === 'SIMULATED').length;
  });

  quotaMeters = computed(() => {
    const u = this.subSvc.status()?.uso;
    if (!u) return [];
    const pct = (used: number, lim: number) => (lim <= 0 ? 12 : Math.min(100, Math.round((used / lim) * 100)));
    return [
      { label: 'Usuarios Internos', usedLabel: `${u.usuariosUsados}`, limitLabel: u.usuariosLimite < 0 ? '∞' : `${u.usuariosLimite}`, percent: pct(u.usuariosUsados, u.usuariosLimite) },
      { label: 'Políticas Activas', usedLabel: `${u.politicasActivas}`, limitLabel: u.politicasLimite < 0 ? '∞' : `${u.politicasLimite}`, percent: pct(u.politicasActivas, u.politicasLimite) },
      { label: 'Trámites del Mes', usedLabel: `${u.tramitesMes}`, limitLabel: u.tramitesMesLimite < 0 ? '∞' : `${u.tramitesMesLimite}`, percent: pct(u.tramitesMes, u.tramitesMesLimite) },
      { label: 'Storage S3', usedLabel: this.formatBytes(u.storageBytesUsados), limitLabel: this.formatBytes(u.storageBytesLimite), percent: pct(u.storageBytesUsados, u.storageBytesLimite) },
    ];
  });

  ngOnInit(): void {
    const tenantId = this.auth.usuario()?.tenantId;
    this.route.queryParams.subscribe((params) => {
      const sessionId = params['session_id'];
      const status = params['status'];
      if (sessionId && !params['simulated']) {
        this.processing.set(true);
        this.subSvc.verifySession(tenantId, sessionId).subscribe({
          next: (res) => {
            this.processing.set(false);
            this.syncLocalCurrency(res);
            this.bannerType.set('success');
            this.bannerMsg.set('Pago verificado en Stripe y suscripción activada correctamente.');
            this.viewMode.set('history');
            this.router.navigate([], { queryParams: { tab: 'suscripcion' }, replaceUrl: true });
          },
          error: (err) => {
            this.processing.set(false);
            this.bannerType.set('info');
            this.bannerMsg.set(err.error?.message || 'No se pudo confirmar la sesión de Stripe.');
          },
        });
      } else if (status === 'canceled') {
        this.bannerType.set('info');
        this.bannerMsg.set('Checkout cancelado. No se realizó ningún cargo.');
      }
    });

    this.subSvc.getStatus(tenantId).subscribe({
      next: (res) => this.syncLocalCurrency(res),
    });
  }

  private syncLocalCurrency(res: any): void {
    const mon = res?.tenant?.monedaPreferida;
    if (mon === 'BOB' || mon === 'USD') this.currency.set(mon);
    const inter = res?.tenant?.intervaloFacturacion;
    if (inter === 'YEAR' || inter === 'MONTH') this.interval.set(inter);
  }

  getPlanButtonLabel(plan: PlanCatalogItem, currentPlan: string): string {
    if (plan.codigo === 'STARTER') {
      return currentPlan === 'STARTER' ? 'Plan Gratuito Actual' : 'Cambiar a Starter';
    }
    if (currentPlan === plan.codigo) {
      return `Pagar Renovación / Ciclo con Stripe (${this.currency()})`;
    }
    return `Pagar / Suscribirse con Stripe (${this.currency()})`;
  }

  formatPrecio(plan: PlanCatalogItem): string {
    const isYear = this.interval() === 'YEAR';
    const val = this.currency() === 'BOB'
      ? (isYear ? plan.precioAnualBob : plan.precioMensualBob)
      : (isYear ? plan.precioAnualUsd : plan.precioMensualUsd);
    return this.formatMoney(val, this.currency());
  }

  formatMoney(val: number, cur: 'USD' | 'BOB'): string {
    return cur === 'BOB' ? `Bs. ${val}` : `$${val} USD`;
  }

  formatBytes(bytes: number): string {
    if (!bytes || bytes < 0) return 'Ilimitado';
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
    return `${(bytes / (1024 * 1024 * 1024)).toFixed(1)} GB`;
  }

  seleccionarPlan(plan: PlanCatalogItem): void {
    const tenantId = this.auth.usuario()?.tenantId;
    this.processing.set(true);
    this.checkoutError.set('');

    this.subSvc
      .createCheckout({
        tenantId,
        plan: plan.codigo,
        interval: this.interval(),
        currency: this.currency(),
      })
      .subscribe({
        next: (res) => {
          this.processing.set(false);
          if (res.directSwitch) {
            this.subSvc.getStatus(tenantId).subscribe();
            this.bannerType.set('success');
            this.bannerMsg.set('Plan cambiado a Starter correctamente.');
            return;
          }
          if (res.simulated && res.sessionId) {
            const st = this.subSvc.status();
            this.cardForm.email = st?.tenant?.emailContacto || this.auth.usuario()?.email || '';
            this.cardForm.nit = st?.tenant?.nit || '';
            this.cardForm.holder = this.auth.usuario()?.nombre || '';
            this.pendingCheckout.set({
              sessionId: res.sessionId,
              plan,
              interval: this.interval(),
              currency: this.currency(),
              monto: Number(res.monto ?? (this.currency() === 'BOB'
                ? (this.interval() === 'YEAR' ? plan.precioAnualBob : plan.precioMensualBob)
                : (this.interval() === 'YEAR' ? plan.precioAnualUsd : plan.precioMensualUsd))),
            });
            return;
          }
          if (res.checkoutUrl) {
            window.location.href = res.checkoutUrl;
          }
        },
        error: (err) => {
          this.processing.set(false);
          this.bannerType.set('info');
          this.bannerMsg.set(err.error?.message || 'Error iniciando checkout con Stripe.');
        },
      });
  }

  autocompletarTarjetaPrueba(): void {
    const st = this.subSvc.status();
    this.cardForm = {
      email: this.cardForm.email || st?.tenant?.emailContacto || this.auth.usuario()?.email || 'admin@empresa.com',
      nit: this.cardForm.nit || st?.tenant?.nit || '1020304050',
      number: '4242 4242 4242 4242',
      expiry: '12/28',
      cvc: '424',
      holder: this.cardForm.holder || this.auth.usuario()?.nombre || 'Administrador BPM',
    };
  }

  detectarMarcaTarjeta(): string {
    const digits = (this.cardForm.number || '').replace(/\D/g, '');
    if (digits.startsWith('5')) return 'Mastercard';
    if (digits.startsWith('3')) return 'Amex';
    return 'Visa';
  }

  confirmarPagoCheckout(): void {
    const pc = this.pendingCheckout();
    if (!pc) return;

    const digits = (this.cardForm.number || '').replace(/\D/g, '');
    if (digits.length < 12) {
      this.checkoutError.set('Ingresa un número de tarjeta válido o usa "Autocompletar Tarjeta Test (4242)".');
      return;
    }
    if (!this.cardForm.expiry.trim() || !this.cardForm.cvc.trim()) {
      this.checkoutError.set('Completa la fecha de vencimiento y el código CVC.');
      return;
    }

    const tenantId = this.auth.usuario()?.tenantId;
    const last4 = digits.slice(-4);
    const brand = this.detectarMarcaTarjeta();
    this.checkoutError.set('');
    this.processing.set(true);

    this.subSvc
      .verifySession(tenantId, pc.sessionId, {
        cardLast4: last4,
        cardBrand: brand,
        cardHolder: this.cardForm.holder,
        nitFacturacion: this.cardForm.nit,
        emailFacturacion: this.cardForm.email,
      })
      .subscribe({
        next: (updated) => {
          this.processing.set(false);
          this.pendingCheckout.set(null);
          this.syncLocalCurrency(updated);
          this.bannerType.set('success');
          this.bannerMsg.set(
            `Pago aprobado (${this.formatMoney(pc.monto, pc.currency)}). Plan ${pc.plan.nombreComercial} activo y factura emitida.`
          );
          if (updated?.historial?.length) {
            this.selectedInvoice.set(updated.historial[0]);
          }
          this.viewMode.set('history');
        },
        error: (err) => {
          this.processing.set(false);
          this.checkoutError.set(err.error?.message || 'Error procesando el cobro.');
        },
      });
  }

  verificarPagoPendiente(sessionId: string): void {
    const tenantId = this.auth.usuario()?.tenantId;
    this.processing.set(true);
    this.subSvc.verifySession(tenantId, sessionId).subscribe({
      next: (res) => {
        this.processing.set(false);
        this.syncLocalCurrency(res);
        this.bannerType.set('success');
        this.bannerMsg.set('Pago confirmado en Stripe. Suscripción activada y factura actualizada.');
      },
      error: (err) => {
        this.processing.set(false);
        this.bannerType.set('info');
        this.bannerMsg.set(err.error?.message || 'La sesión de Stripe aún figura como pendiente de pago.');
      },
    });
  }

  abrirPortalStripe(): void {
    const tenantId = this.auth.usuario()?.tenantId;
    this.processing.set(true);
    this.subSvc.openPortal(tenantId).subscribe({
      next: (res) => {
        this.processing.set(false);
        if (res.simulated) {
          this.viewMode.set('history');
          this.bannerType.set('info');
          this.bannerMsg.set(res.mensaje || 'Modo pasarela integrada activo: revisa aquí tus facturas y pagos.');
        } else if (res.portalUrl) {
          window.open(res.portalUrl, '_blank');
        }
      },
      error: () => this.processing.set(false),
    });
  }

  toggleCancelacion(cancelar: boolean): void {
    const tenantId = this.auth.usuario()?.tenantId;
    this.processing.set(true);
    this.subSvc.toggleCancelAtPeriodEnd(tenantId, cancelar).subscribe({
      next: () => {
        this.processing.set(false);
        this.bannerType.set('info');
        this.bannerMsg.set(cancelar ? 'Se programó la cancelación al final del periodo actual.' : 'Renovación automática reactivada.');
      },
      error: () => this.processing.set(false),
    });
  }

  imprimirRecibo(): void {
    window.print();
  }
}
