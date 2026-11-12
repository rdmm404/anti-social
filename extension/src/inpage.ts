/**
 * Runs in the page's own world, where YouTube's data is. Each time YouTube finishes loading a
 * page it leaves what the content script can't see from the DOM on <html>: the channel's ID on a
 * channel page, and the video's details on a watch page.
 */
document.addEventListener("yt-navigate-finish", (event) => {
  const response = (event as CustomEvent).detail?.response;
  const channel = response?.response?.metadata?.channelMetadataRenderer;
  const video = response?.playerResponse?.videoDetails;
  const data = document.documentElement.dataset;
  if (channel?.externalId) {
    data.asChannel = JSON.stringify({ id: channel.externalId, name: channel.title ?? "", path: location.pathname });
  } else delete data.asChannel;
  if (video?.videoId) {
    data.asVideo = JSON.stringify({
      id: video.videoId,
      title: video.title ?? "",
      channel: video.author ?? "",
      channel_id: video.channelId ?? "",
      duration: Number(video.lengthSeconds) || null,
    });
  } else delete data.asVideo;
});
