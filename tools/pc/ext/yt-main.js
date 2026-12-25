// BackLife on YouTube, the part that runs as the page itself.
//
// A video's tags and its category ("Gaming", "Education"...) are known to the player but
// are not written anywhere on the page. This hands them to yt.js, which decides. A video
// about a banned topic often does not say so in its title; its tags usually do.
(function () {
  'use strict';
  function send() {
    try {
      var p = document.getElementById('movie_player');
      var r = p && p.getPlayerResponse && p.getPlayerResponse();
      var vd = r && r.videoDetails;
      if (!vd || !vd.videoId) return;
      var mf = r.microformat && r.microformat.playerMicroformatRenderer;
      document.dispatchEvent(new CustomEvent('backlife-video', {
        detail: JSON.stringify({
          id: vd.videoId,
          playing: !!(p.getPlayerState && p.getPlayerState() === 1),
          title: vd.title || '',
          author: vd.author || '',
          keywords: (vd.keywords || []).slice(0, 60),
          category: (mf && mf.category) || ''
        })
      }));
    } catch (e) {}
  }
  setInterval(send, 600);
  document.addEventListener('yt-navigate-finish', function () { setTimeout(send, 250); });
})();
