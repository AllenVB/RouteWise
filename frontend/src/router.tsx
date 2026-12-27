import { createBrowserRouter, Navigate } from 'react-router';
import { AppShell, type NavItem } from './components/layout/AppShell';
import { LoginPage } from './features/auth/LoginPage';
import { RequireRole } from './features/auth/RequireRole';
import { CourierChangesPage } from './features/courier/CourierChangesPage';
import { CourierStopPage } from './features/courier/CourierStopPage';
import { MyShipmentDetailPage, MyShipmentsPage } from './features/recipient/MyShipmentsPage';
import { NotificationsPage } from './features/recipient/NotificationsPage';
import { RecipientShell } from './features/recipient/RecipientShell';
import { NewShipmentPage } from './features/shipments/NewShipmentPage';
import { ShipmentListPage } from './features/shipments/ShipmentListPage';

// Harita kullanan ekranlar tembel yüklenir: MapLibre tek başına ~1 MB'tır ve
// giriş ya da kargo listesi için indirilmesi gereksizdir.
const verification = () =>
  import('./features/verification/VerificationQueuePage').then((m) => ({ Component: m.VerificationQueuePage }));
const planning = () => import('./features/planning/PlanningPage').then((m) => ({ Component: m.PlanningPage }));
// Karşılaştırma ekranı harita ve Recharts taşır; yalnızca açıldığında indirilir.
const savings = () => import('./features/analytics/SavingsPage').then((m) => ({ Component: m.SavingsPage }));
const etaAccuracy = () =>
  import('./features/analytics/EtaAccuracyPage').then((m) => ({ Component: m.EtaAccuracyPage }));
const comparison = () =>
  import('./features/comparison/ComparisonPage').then((m) => ({ Component: m.ComparisonPage }));
const orders = () => import('./features/orders/OrdersPage').then((m) => ({ Component: m.OrdersPage }));
const route = () => import('./features/route/RoutePage').then((m) => ({ Component: m.RoutePage }));
const algorithmPage = () => import('./features/algorithm/AlgorithmPage').then((m) => ({ Component: m.AlgorithmPage }));
const labPage = () => import('./features/lab/LabPage').then((m) => ({ Component: m.LabPage }));
const transferPage = () => import('./features/transfer/DepotTransferPage').then((m) => ({ Component: m.DepotTransferPage }));
const depotsPage = () => import('./features/depots/DepotsPage').then((m) => ({ Component: m.DepotsPage }));
const courierRoute = () => import('./features/courier/CourierRoutePage').then((m) => ({ Component: m.CourierRoutePage }));
const myAddresses = () => import('./features/recipient/MyAddressesPage').then((m) => ({ Component: m.MyAddressesPage }));

// Tembel rota doğrudan açıldığında (sayfa yenileme) modül gelene kadar gösterilir.
const loading = <p className="muted">Yükleniyor…</p>;

// Sade akış: sipariş gir, günün rotasını oluştur. Eski ekranlar (kargo listesi, adres
// doğrulama, ayrıntılı planlama, algoritma karşılaştırması, raporlar) adresleriyle
// açılmaya devam eder ama menüde yoktur.
const companyNav: NavItem[] = [
  { to: '/firma/siparisler', label: 'Siparişler' },
  { to: '/firma/rota', label: 'Rota' },
  { to: '/firma/depolar', label: 'Depolar' },
  { to: '/firma/plan-gercek', label: 'Plan ve gerçek' },
  { to: '/firma/depo-transfer', label: 'Depo transfer' },
  { to: '/firma/algoritma', label: 'Algoritma' },
  { to: '/firma/laboratuvar', label: 'Laboratuvar' },
];
const courierNav: NavItem[] = [{ to: '/kurye', label: 'Bugünkü rotam' }];

export const router = createBrowserRouter([
  { path: '/giris', element: <LoginPage /> },
  {
    path: '/firma',
    element: <RequireRole role="COMPANY"><AppShell nav={companyNav} /></RequireRole>,
    children: [
      { index: true, element: <Navigate to="siparisler" replace /> },
      { path: 'siparisler', lazy: orders, hydrateFallbackElement: loading },
      { path: 'rota', lazy: route, hydrateFallbackElement: loading },
      { path: 'depolar', lazy: depotsPage, hydrateFallbackElement: loading },
      { path: 'depo-transfer', lazy: transferPage, hydrateFallbackElement: loading },
      { path: 'algoritma', lazy: algorithmPage, hydrateFallbackElement: loading },
      { path: 'laboratuvar', lazy: labPage, hydrateFallbackElement: loading },
      { path: 'kargolar', element: <ShipmentListPage /> },
      { path: 'kargolar/yeni', element: <NewShipmentPage /> },
      { path: 'dogrulama', lazy: verification, hydrateFallbackElement: loading },
      { path: 'planlama', lazy: planning, hydrateFallbackElement: loading },
      { path: 'karsilastirma', lazy: comparison, hydrateFallbackElement: loading },
      { path: 'raporlar', lazy: savings, hydrateFallbackElement: loading },
      { path: 'plan-gercek', lazy: etaAccuracy, hydrateFallbackElement: loading },
    ],
  },
  {
    path: '/alici',
    element: <RequireRole role="RECIPIENT"><RecipientShell /></RequireRole>,
    children: [
      { index: true, element: <Navigate to="siparisler" replace /> },
      { path: 'kargolar', element: <MyShipmentsPage /> },
      { path: 'kargolar/:id', element: <MyShipmentDetailPage /> },
      { path: 'adresler', lazy: myAddresses, hydrateFallbackElement: loading },
      { path: 'bildirimler', element: <NotificationsPage /> },
    ],
  },
  {
    path: '/kurye',
    element: <RequireRole role="COURIER"><AppShell nav={courierNav} /></RequireRole>,
    children: [
      { index: true, lazy: courierRoute, hydrateFallbackElement: loading },
      { path: 'durak/:id', element: <CourierStopPage /> },
      { path: 'degisiklikler', element: <CourierChangesPage /> },
    ],
  },
  { path: '*', element: <Navigate to="/giris" replace /> },
]);
