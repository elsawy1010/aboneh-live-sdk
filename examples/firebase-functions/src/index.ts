import { setGlobalOptions } from 'firebase-functions/v2';
import { abonehLive } from './abonehLive';

// Keep the default region in one place; the callable overrides it in its own options.
setGlobalOptions({ region: 'europe-west1', maxInstances: 10 });

export { abonehLive };
