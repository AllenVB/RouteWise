import type { Role } from '../../types/api';

export function homeOf(role: Role): string {
  switch (role) {
    case 'COMPANY':
      return '/firma/siparisler';
    case 'RECIPIENT':
      return '/alici/kargolar';
    case 'COURIER':
      return '/kurye';
  }
}
