// BackLife: the bare player YouTube offers to other sites, opened as a page of its own.
// None of the rules could look inside it.
(function () {
  'use strict';
  var show = function () { window.BL.block('This player is off', 'Open the video on YouTube itself.', 'https://www.youtube.com/feed/you', 'Go to YouTube'); };
  show();
  setInterval(function () { if (!window.BL.blocked()) show(); }, 1000);
})();
