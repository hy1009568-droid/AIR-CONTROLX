
document.addEventListener("DOMContentLoaded", function () {

  const startBtn = document.getElementById("start");
  const accessibilityBtn = document.getElementById("accessibility");
  const cameraBox = document.querySelector(".camera");
  const cameraText = document.getElementById("camera-text");
  const cameraSmall = document.getElementById("camera-small");
  const cameraIcon = document.querySelector(".camera-icon");
  const trackingStatus = document.getElementById("tracking-status");
  const handStatus = document.getElementById("hand-status");

  let stream = null;
  let hands = null;
  let video = null;
  let running = false;
  let processing = false;
  let lastX = null;
  let lastY = null;
  let lastSwipe = 0;
  let animationId = null;

  function status(title, subtitle) {
    cameraText.textContent = title;
    cameraSmall.textContent = subtitle;
  }

  async function stopSystem() {
    running = false;

    if (animationId !== null) {
      cancelAnimationFrame(animationId);
      animationId = null;
    }

    if (hands) {
      try {
        await hands.close();
      } catch (e) {
        console.log(e);
      }
    }

    if (stream) {
      stream.getTracks().forEach(function(track) {
        track.stop();
      });
    }

    if (video) {
      video.pause();
      video.srcObject = null;
      video.remove();
    }

    stream = null;
    hands = null;
    video = null;
    processing = false;
    lastX = null;
    lastY = null;

    cameraIcon.style.display = "block";
    trackingStatus.textContent = "AI VISION: STANDBY";
    handStatus.textContent = "STANDBY";
    status("CAMERA PREVIEW", "STOPPED");

    startBtn.textContent = "INITIALIZE SYSTEM";
    startBtn.disabled = false;
  }

  async function startSystem() {
    try {
      startBtn.disabled = true;
      startBtn.textContent = "LOADING...";

      trackingStatus.textContent = "AI VISION: LOADING";
      status("CONNECTING CAMERA", "PLEASE WAIT...");

      if (!navigator.mediaDevices ||
          !navigator.mediaDevices.getUserMedia) {
        throw new Error("CAMERA NEEDS HTTPS OR PERMITTED WEBVIEW");
      }

      if (typeof window.Hands !== "function") {
        throw new Error("MEDIAPIPE NOT LOADED - CHECK INTERNET");
      }

      stream = await navigator.mediaDevices.getUserMedia({
        audio: false,
        video: {
          facingMode: "user",
          width: { ideal: 320 },
          height: { ideal: 240 },
          frameRate: { ideal: 15, max: 20 }
        }
      });

      video = document.createElement("video");
      video.autoplay = true;
      video.muted = true;
      video.playsInline = true;
      video.srcObject = stream;

      cameraBox.appendChild(video);
      await video.play();

      cameraIcon.style.display = "none";

      hands = new window.Hands({
        locateFile: function(file) {
          return "https://cdn.jsdelivr.net/npm/@mediapipe/hands/" + file;
        }
      });

      hands.setOptions({
        maxNumHands: 1,
        modelComplexity: 0,
        minDetectionConfidence: 0.65,
        minTrackingConfidence: 0.6
      });

      hands.onResults(function(results) {
        if (!running) return;

        const hand = results.multiHandLandmarks &&
                     results.multiHandLandmarks[0];

        if (!hand) {
          status("SHOW YOUR HAND", "SEARCHING...");
          handStatus.textContent = "SEARCHING";
          lastX = null;
          lastY = null;
          return;
        }

        const tips = [8, 12, 16, 20];
        const joints = [6, 10, 14, 18];

        let extended = 0;

        for (let i = 0; i < 4; i++) {
          if (hand[tips[i]].y < hand[joints[i]].y) {
            extended++;
          }
        }

        const now = Date.now();
        const x = hand[0].x;
        const y = hand[0].y;

        if (lastX !== null && lastY !== null && now - lastSwipe > 900) {
          const movement = x - lastX;
          // Compare against the last gesture anchor, not the immediately
          // previous camera frame; per-frame motion is too small to cross
          // the threshold on typical phones.
          const verticalMovement = y - lastY;

          if (Math.abs(verticalMovement) > 0.12) {
            const direction = verticalMovement > 0 ? "up" : "down";
            let actionText = "VERTICAL SWIPE DETECTED";
            if (window.AndroidBridge &&
                typeof window.AndroidBridge.isAccessibilityEnabled === "function" &&
                window.AndroidBridge.isAccessibilityEnabled()) {
              const dispatched = window.AndroidBridge.scroll(direction);
              actionText = dispatched ? "PHONE SCROLL: " + direction.toUpperCase() : "SCROLL NOT AVAILABLE";
            } else if (window.AndroidBridge) {
              actionText = "ENABLE ACCESSIBILITY TO SCROLL";
            }
            status(actionText, "GESTURE DETECTED");
            handStatus.textContent = "SCROLL GESTURE";
            lastSwipe = now;
            lastX = x;
            lastY = y;
            return;
          }

          if (Math.abs(movement) > 0.16) {
            status(
              movement > 0 ? "HAND MOVED RIGHT" : "HAND MOVED LEFT",
              "SWIPE DETECTED"
            );

            handStatus.textContent = "SWIPE DETECTED";
            lastSwipe = now;
            lastX = x;
            return;
          }
        }

        lastX = x;
        // Initialize the vertical anchor once, then keep it until a swipe fires.
        // Without this initialization lastY stays null and vertical swipes never run.
        if (lastY === null) lastY = y;

        if (now - lastSwipe < 900) return;

        cameraSmall.textContent = "FINGERS: " + extended + " / 4";

        if (extended >= 3) {
          cameraText.textContent = "OPEN PALM DETECTED";
        } else if (extended === 0) {
          cameraText.textContent = "FIST DETECTED";
        } else {
          cameraText.textContent = "HAND DETECTED";
        }

        handStatus.textContent = "ACTIVE";
        trackingStatus.textContent = "AI VISION: ACTIVE";
      });

      running = true;

      trackingStatus.textContent = "AI VISION: ACTIVE";
      handStatus.textContent = "ACTIVE";
      startBtn.textContent = "STOP SYSTEM";
      status("SHOW YOUR HAND", "INITIALIZING AI...");

      async function detect() {
        if (!running) return;

        if (!processing && video &&
            video.readyState >= 2 && hands) {

          processing = true;

          try {
            await hands.send({ image: video });
          } catch (error) {
            console.error(error);
          }

          processing = false;
        }

        if (running) {
          animationId = requestAnimationFrame(detect);
        }
      }

      detect();

    } catch (error) {
      console.error("AIR CONTROL X:", error);

      trackingStatus.textContent = "AI VISION: ERROR";
      handStatus.textContent = "ERROR";
      status("SYSTEM ERROR", error.message);

      if (stream) {
        stream.getTracks().forEach(function(track) {
          track.stop();
        });
      }

      if (video) video.remove();

      stream = null;
      video = null;
      hands = null;
      running = false;

      startBtn.textContent = "RETRY";

    } finally {
      startBtn.disabled = false;
    }
  }

  if (accessibilityBtn) {
    accessibilityBtn.addEventListener("click", function() {
      if (window.AndroidBridge && typeof window.AndroidBridge.requestAccessibilitySettings === "function") {
        window.AndroidBridge.requestAccessibilitySettings();
      } else {
        status("ANDROID APP REQUIRED", "PHONE SCROLL IS AVAILABLE IN THE APK");
      }
    });
  }

  startBtn.addEventListener("click", function() {
    if (running) {
      stopSystem();
    } else {
      startSystem();
    }
  });

  console.log("AIR CONTROL X READY");

});
