use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
use std::sync::{
    atomic::{AtomicBool, Ordering},
    Arc, Mutex,
};
use std::time::{Duration, Instant};

pub(crate) struct Server {
    pub(crate) url: String,
    requests: Arc<Mutex<Vec<String>>>,
    stop: Arc<AtomicBool>,
    worker: Option<std::thread::JoinHandle<()>>,
}

impl Server {
    pub(crate) fn new(responses: Vec<&'static str>) -> Self {
        Self::serve(responses, |stream, response| {
            stream.write_all(response.as_bytes()).expect("response");
        })
    }

    fn serve(
        responses: Vec<&'static str>,
        mut respond: impl FnMut(&mut std::net::TcpStream, &str) + Send + 'static,
    ) -> Self {
        let listener = TcpListener::bind("127.0.0.1:0").expect("loopback listener");
        listener.set_nonblocking(true).unwrap();
        let url = format!("http://{}", listener.local_addr().unwrap());
        let stop = Arc::new(AtomicBool::new(false));
        let stopped = stop.clone();
        let requests = Arc::new(Mutex::new(Vec::new()));
        let captured = requests.clone();
        let worker = std::thread::spawn(move || {
            let deadline = Instant::now() + Duration::from_secs(5);
            for response in responses {
                let mut stream = loop {
                    if stopped.load(Ordering::Acquire) {
                        return;
                    }
                    assert!(
                        Instant::now() < deadline,
                        "Expected HTTP request never arrived"
                    );
                    match listener.accept() {
                        Ok((stream, _)) => break stream,
                        Err(error) if error.kind() == std::io::ErrorKind::WouldBlock => {
                            std::thread::sleep(Duration::from_millis(2))
                        }
                        Err(error) => panic!("accept: {error}"),
                    }
                };
                stream
                    .set_read_timeout(Some(Duration::from_secs(1)))
                    .unwrap();
                stream
                    .set_write_timeout(Some(Duration::from_secs(1)))
                    .unwrap();
                let mut reader = BufReader::new((&mut stream).take(16 * 1024));
                let mut request = String::new();
                loop {
                    assert!(Instant::now() < deadline, "HTTP headers exceeded deadline");
                    let mut line = String::new();
                    assert!(
                        reader.read_line(&mut line).expect("request headers") > 0,
                        "Missing complete headers within 16 KiB"
                    );
                    request.push_str(&line);
                    if line == "\r\n" {
                        break;
                    }
                }
                captured.lock().unwrap().push(request);
                respond(&mut stream, response);
            }
        });
        Self {
            url,
            requests,
            stop,
            worker: Some(worker),
        }
    }

    pub(crate) fn requests(&self) -> Vec<String> {
        self.requests
            .lock()
            .unwrap()
            .iter()
            .map(|request| request.split_inclusive('\n').next().unwrap().to_owned())
            .collect()
    }

    pub(crate) fn request_headers(&self) -> Vec<String> {
        self.requests.lock().unwrap().clone()
    }

    pub(crate) fn finish(mut self) {
        self.worker
            .take()
            .unwrap()
            .join()
            .expect("HTTP fixture failed");
    }
}

impl Drop for Server {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Release);
        if let Some(worker) = self.worker.take() {
            let _ = worker.join();
        }
    }
}

pub(crate) fn client_builder() -> reqwest::ClientBuilder {
    reqwest::Client::builder()
        .no_proxy()
        .timeout(Duration::from_secs(3))
}

pub(crate) fn client() -> reqwest::Client {
    client_builder().build().unwrap()
}

pub(crate) fn cancel_stalled<T>(
    id: i64,
    responses: Vec<&'static str>,
    stalled_request: usize,
    partial_body: bool,
    run: impl FnOnce(&str) -> T,
) -> T {
    let (done, wait) = std::sync::mpsc::channel();
    let (report, observed) = std::sync::mpsc::channel();
    let mut count = 0;
    let server = Server::serve(responses, move |stream, response| {
        count += 1;
        if count != stalled_request {
            stream.write_all(response.as_bytes()).unwrap();
            return;
        }
        let split = if partial_body {
            response.find("\r\n\r\n").unwrap() + 5
        } else {
            0
        };
        stream.write_all(&response.as_bytes()[..split]).unwrap();
        crate::cancel_lookup(id);
        let exited = wait.recv_timeout(Duration::from_secs(1)).is_ok();
        report.send(exited).unwrap();
        if !exited {
            let _ = stream.write_all(&response.as_bytes()[split..]);
        }
    });
    let result = run(&server.url);
    let _ = done.send(());
    let exited = observed.recv_timeout(Duration::from_secs(2)).unwrap();
    let requests = server.requests();
    eprintln!(
        "id={id} partial_body={partial_body} exited_before_release={exited} requests={requests:?}"
    );
    assert_eq!(requests.len(), stalled_request);
    assert!(
        exited,
        "lookup still waited for the server after cancellation"
    );
    result
}
