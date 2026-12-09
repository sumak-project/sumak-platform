import { registerRootComponent } from 'expo';
import App from './App';
import { registerBackgroundHandler } from './src/push/push';

// Must be registered outside React so it also runs when the app is in the background.
registerBackgroundHandler();
registerRootComponent(App);
