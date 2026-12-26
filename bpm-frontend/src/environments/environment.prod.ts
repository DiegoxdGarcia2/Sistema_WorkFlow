const wsProtocol = typeof window !== 'undefined' && window.location?.protocol === 'https:' ? 'wss:' : 'ws:';
const wsHost = typeof window !== 'undefined' && window.location?.host ? window.location.host : 'localhost';

export const environment = {
  production: true,
  apiUrl: '/api',
  aiServiceUrl: '/api/ai-proxy',
  wsUrl: typeof window !== 'undefined' ? `${wsProtocol}//${wsHost}/ws-bpm` : '/ws-bpm',
  onlyofficeUrl: ''
};
