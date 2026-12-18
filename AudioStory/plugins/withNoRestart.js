// تغيير حجم الشاشة (نافذة صغيرة / تقسيم الشاشة / تدوير / تغيير الخط أو الثيم) كان بيقفل التطبيق ويفتحه من الأول.
// هنا بنقول لأندرويد إن التطبيق هيتعامل مع التغييرات دي بنفسه ⇒ الشغل يكمّل من غير ما يتقفل.
const { withAndroidManifest } = require('expo/config-plugins');
const ALL = 'keyboard|keyboardHidden|orientation|screenSize|smallestScreenSize|screenLayout|uiMode|density|fontScale|locale|layoutDirection|navigation|touchscreen|mcc|mnc';
module.exports = function withNoRestart(config) {
  return withAndroidManifest(config, c => {
    const app = c.modResults.manifest.application && c.modResults.manifest.application[0];
    (app && app.activity || []).forEach(a => {
      if (/MainActivity$/.test(a.$['android:name'] || '')) { a.$['android:configChanges'] = ALL; a.$['android:resizeableActivity'] = 'true'; }
    });
    return c;
  });
};
