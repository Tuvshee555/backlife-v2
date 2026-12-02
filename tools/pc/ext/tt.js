// BackLife: TikTok is off altogether.
(function () {
  'use strict';
  window.BL.block('TikTok is off', 'Same as on your phone.');
  setInterval(function () { if (!window.BL.blocked()) window.BL.block('TikTok is off', 'Same as on your phone.'); }, 1000);
})();
